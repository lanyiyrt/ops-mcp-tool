package com.szse.mcpserver.law.service;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import com.szse.mcpserver.config.LegalBasisSearchProperties;
import com.szse.mcpserver.law.gateway.DeepSeekGateway;
import com.szse.mcpserver.law.gateway.LakeSearchGateway;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LegalBasisModels.SearchRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Slf4j
public class LegalBasisSearchService {
    private static final String SHENZHEN_STOCK_EXCHANGE = "深圳证券交易所";
    private static final Set<String> EXPERT_TYPES = Set.of(
        "exchange_rules", "securities_compliance", "laws_and_regulations");
    private static final Set<String> CANDIDATE_RELATIONS = Set.of(
        "DIRECT_RULE", "SUBJECT_DEFINITION", "PROCEDURE", "EXCEPTION", "EXCLUSION",
        "REFERRAL", "BACKGROUND");
    private static final Set<String> ARTICLE_RELATIONS = Set.of(
        "SCOPE", "DEFINITION", "DIRECT_RULE", "PROCEDURE", "EXCEPTION", "EXCLUSION",
        "REFERRAL", "EFFECT", "LIABILITY", "BACKGROUND", "UNKNOWN");
    private static final Set<String> CONCLUSION_EFFECTS = Set.of(
        "SUPPORTS", "LIMITS", "EXCLUDES", "REFERS", "BACKGROUND", "UNKNOWN");
    private static final Pattern ARTICLE_START = Pattern.compile(
        "(?m)(?=^\\s*第[零〇一二三四五六七八九十百千万亿两0-9]+条(?:之[零〇一二三四五六七八九十百千万亿两0-9]+)?)");
    private static final Pattern ARTICLE_NUMBER = Pattern.compile(
        "第([零〇一二三四五六七八九十百千万亿两0-9]+)条(?:之([零〇一二三四五六七八九十百千万亿两0-9]+))?");
    private static final Pattern PAGE_NUMBER_LINE = Pattern.compile(
        "(?m)^[\\p{Zs}\\t]*[-—–－]?[\\p{Zs}\\t]*\\d{1,4}[\\p{Zs}\\t]*[-—–－]?[\\p{Zs}\\t]*\\r?$");
    private static final Pattern CLAUSE_BOUNDARY = Pattern.compile(
        "(?=（[一二三四五六七八九十百千万0-9]+）)|[；。]");
    private static final double ORDERED_CLAUSE_MATCH_THRESHOLD = 0.9;
    private static final int MIN_MATCH_CLAUSE_LENGTH = 8;
    private static final int REGULATION_DOCUMENT_TYPE = 0;

    private final LegalBasisSearchProperties properties;
    private final LawKnowledgeProperties lawProperties;
    private final DeepSeekGateway deepSeek;
    private final LakeSearchGateway lakeSearch;
    private final LegalDocumentTextExtractor documentTextExtractor;
    private final LawNameStandardizer lawNameStandardizer;
    private final LegalCitationExtractor legalCitationExtractor;
    private final LegalBasisPromptTemplates promptTemplates;
    private final LawHttpClient http;
    private final Executor plannerExecutor;
    private final Executor documentExecutor;
    private final Executor extractorExecutor;
    private final Executor extractorAttemptExecutor;

    public LegalBasisSearchService(
        LegalBasisSearchProperties properties,
        LawKnowledgeProperties lawProperties,
        DeepSeekGateway deepSeek,
        LakeSearchGateway lakeSearch,
        LegalDocumentTextExtractor documentTextExtractor,
        LawNameStandardizer lawNameStandardizer,
        LegalCitationExtractor legalCitationExtractor,
        LegalBasisPromptTemplates promptTemplates,
        LawHttpClient http,
        @Qualifier("legalBasisPlannerExecutor") Executor plannerExecutor,
        @Qualifier("legalBasisDocumentExecutor") Executor documentExecutor,
        @Qualifier("legalBasisExtractorExecutor") Executor extractorExecutor,
        @Qualifier("legalBasisExtractorAttemptExecutor") Executor extractorAttemptExecutor) {
        this.properties = properties;
        this.lawProperties = lawProperties;
        this.deepSeek = deepSeek;
        this.lakeSearch = lakeSearch;
        this.documentTextExtractor = documentTextExtractor;
        this.lawNameStandardizer = lawNameStandardizer;
        this.legalCitationExtractor = legalCitationExtractor;
        this.promptTemplates = promptTemplates;
        this.http = http;
        this.plannerExecutor = plannerExecutor;
        this.documentExecutor = documentExecutor;
        this.extractorExecutor = extractorExecutor;
        this.extractorAttemptExecutor = extractorAttemptExecutor;
    }

    public Map<String, Object> search(SearchRequest request) {
        if (request.query().isBlank()) {
            throw new IllegalArgumentException("query 不能为空");
        }
        String repositoryId = repositoryId();
        List<String> warnings = new ArrayList<>();
        List<LegalCitationExtractor.CitedLaw> citations =
            legalCitationExtractor.extract(request.query());
        SearchPlan plan = planWithConsensus(request, citations, warnings);
        log.info("法规名称：{}", plan);
        List<SourceDocument> documents = retrieveDocuments(plan, repositoryId, warnings);
        if (documents.isEmpty()) {
            return result(request, plan, List.of(), warnings,
                "已完成候选法规规划，但未能从 LakeSearch 查询并下载到可分析的法规原文",
                ExtractionConsensus.empty());
        }

        ExtractionOutcome extraction = extractRules(request, documents, citations, warnings);

        List<Map<String, Object>> rules = validateRankAndMap(
            extraction.candidates(), request.topN(), warnings);
        String summary = rules.isEmpty()
            ? "已完成法规原文分析，但没有法条达到相关度和原文一致性要求"
            : "已通过候选法规规划、LakeSearch 原文检索、条文级分析和原文一致性校验";
        return result(request, plan, rules, warnings, summary, extraction.consensus());
    }

    private ExtractionOutcome extractRules(SearchRequest request,
        List<SourceDocument> documents, List<LegalCitationExtractor.CitedLaw> citations,
        List<String> warnings) {
        List<CompletableFuture<ExtractionResult>> tasks = new ArrayList<>();
        for (SourceDocument document : documents) {
            List<String> batches = articleBatches(document.content());
            int limit = Math.min(batches.size(), properties.getMaxBatchesPerDocument());
            if (batches.size() > limit) {
                warnings.add("法规《" + document.name() + "》内容过长，仅分析前 " + limit
                    + " 个条文批次");
            }
            for (int index = 0; index < limit; index++) {
                String batch = batches.get(index);
                tasks.add(CompletableFuture.supplyAsync(
                    () -> extractBatch(request, document, batch, citations), extractorExecutor));
            }
        }

        log.info("法规条文并行提取开始，documentCount={}, taskCount={}, concurrency={}",
            documents.size(), tasks.size(), properties.getExtractorConcurrency());
        List<RuleCandidate> candidates = new ArrayList<>();
        int totalAttempts = 0;
        int thirdAttemptBatches = 0;
        for (CompletableFuture<ExtractionResult> task : tasks) {
            ExtractionResult extraction = join(task);
            candidates.addAll(extraction.candidates());
            warnings.addAll(extraction.warnings());
            totalAttempts += extraction.attemptCount();
            if (extraction.thirdAttemptTriggered()) {
                thirdAttemptBatches++;
            }
        }
        log.info("法规条文并行提取结束，taskCount={}, candidateCount={}", tasks.size(),
            candidates.size());
        log.info("法规条文候选结果candidates：{}", candidates);
        return new ExtractionOutcome(candidates,
            new ExtractionConsensus(totalAttempts, thirdAttemptBatches));
    }

    private ExtractionResult extractBatch(SearchRequest request, SourceDocument document,
        String batch, List<LegalCitationExtractor.CitedLaw> citations) {
        LegalBasisSearchProperties.Extractor consensus = properties.getConsensus().getExtractor();
        if (!consensus.isEnabled()) {
            return extractAttempt(request, document, batch, 1);
        }
        List<ExtractionResult> attempts = new ArrayList<>();
        int initialAttempts = clamp(consensus.getInitialAttempts(), 1,
            Math.max(1, consensus.getMaxAttempts()));
        List<CompletableFuture<ExtractionResult>> attemptTasks = new ArrayList<>();
        for (int attempt = 1; attempt <= initialAttempts; attempt++) {
            int attemptNumber = attempt;
            attemptTasks.add(CompletableFuture.supplyAsync(
                () -> extractAttempt(request, document, batch, attemptNumber),
                extractorAttemptExecutor));
        }
        attemptTasks.forEach(task -> attempts.add(join(task)));
        boolean thirdTriggered = shouldRunAnotherExtractionAttempt(attempts, consensus);
        if (thirdTriggered) {
            int attemptNumber = attempts.size() + 1;
            attempts.add(join(CompletableFuture.supplyAsync(
                () -> extractAttempt(request, document, batch, attemptNumber),
                extractorAttemptExecutor)));
        }
        return mergeExtractionAttempts(document, attempts, citations, thirdTriggered);
    }

    private ExtractionResult extractAttempt(SearchRequest request, SourceDocument document,
        String batch, int attemptNumber) {
        List<String> taskWarnings = new ArrayList<>();
        try {
            String raw = deepSeek.extract(extractorPrompt(request, document, batch));
            List<RuleCandidate> candidates = parseRules(raw, document, taskWarnings);
            return new ExtractionResult(candidates, taskWarnings, 1, false, true);
        } catch (LawHttpClient.DownstreamTimeoutException e) {
            taskWarnings.add("DeepSeek-Flash 条文分析超时，已终止本批次："
                + document.name());
            log.warn(
                "DeepSeek-Flash 条文分析超时，已释放提取线程，document={}, attempt={}, timeout={}, batchContent={}",
                document.name(), attemptNumber, properties.getExtractorRequestTimeout(), batch, e);
            return new ExtractionResult(List.of(), taskWarnings, 1, false, false);
        } catch (RuntimeException e) {
            taskWarnings.add("DeepSeek-Flash 条文分析失败，已忽略本次尝试："
                + document.name());
            log.warn("DeepSeek-Flash 条文分析失败，document={}, attempt={}",
                document.name(), attemptNumber, e);
            return new ExtractionResult(List.of(), taskWarnings, 1, false, false);
        }
    }

    private boolean shouldRunAnotherExtractionAttempt(List<ExtractionResult> attempts,
        LegalBasisSearchProperties.Extractor consensus) {
        if (attempts.size() >= consensus.getMaxAttempts()) {
            return false;
        }
        List<ExtractionResult> successful = attempts.stream()
            .filter(ExtractionResult::success).toList();
        if (successful.size() < attempts.size() || successful.size() < 2) {
            return true;
        }
        Set<String> first = ruleKeys(successful.get(0).candidates());
        Set<String> second = ruleKeys(successful.get(1).candidates());
        return jaccard(first, second) < consensus.getAgreementThreshold();
    }

    private ExtractionResult mergeExtractionAttempts(SourceDocument document,
        List<ExtractionResult> attempts, List<LegalCitationExtractor.CitedLaw> citations,
        boolean thirdTriggered) {
        List<String> warnings = attempts.stream().flatMap(attempt -> attempt.warnings().stream())
            .toList();
        List<ExtractionResult> successful = attempts.stream()
            .filter(ExtractionResult::success).toList();
        if (successful.isEmpty()) {
            return new ExtractionResult(List.of(), warnings, attempts.size(), thirdTriggered,
                false);
        }

        Map<String, RuleVote> votes = new LinkedHashMap<>();
        for (ExtractionResult attempt : successful) {
            Map<String, List<RuleCandidate>> grouped = new LinkedHashMap<>();
            for (RuleCandidate candidate : attempt.candidates()) {
                grouped.computeIfAbsent(ruleKey(candidate), ignored -> new ArrayList<>())
                    .add(candidate);
            }
            for (Map.Entry<String, List<RuleCandidate>> entry : grouped.entrySet()) {
                RuleCandidate representative = bestVerifiedRepresentative(entry.getValue());
                if (representative != null) {
                    votes.computeIfAbsent(entry.getKey(), ignored -> new RuleVote())
                        .add(representative);
                }
            }
        }

        int requiredVotes = successful.size() == 1 ? 1
            : Math.min(properties.getConsensus().getExtractor().getMinimumVotes(),
                successful.size());
        List<RuleCandidate> merged = new ArrayList<>();
        for (RuleVote vote : votes.values()) {
            boolean explicitlyCited = isExplicitlyCited(document, vote.representative(), citations);
            if (vote.count() >= requiredVotes || (explicitlyCited
                && properties.getConsensus().getExtractor().isRetainExplicitCitationSingleton())) {
                merged.add(
                    vote.toRule(successful.size(), explicitlyCited && vote.count() < requiredVotes
                        ? "CITATION_REVIEW" : successful.size() == 1 ? "DEGRADED" : "CONSENSUS"));
            }
        }
        return new ExtractionResult(merged, warnings, attempts.size(), thirdTriggered, true);
    }

    private RuleCandidate bestVerifiedRepresentative(List<RuleCandidate> candidates) {
        return candidates.stream()
            .filter(candidate -> matchSource(candidate.source().content(), candidate.content())
                != SourceMatch.NOT_FOUND)
            .sorted(Comparator.comparingInt((RuleCandidate candidate) ->
                    normalizeText(candidate.content()).length()).reversed()
                .thenComparing(candidate -> normalizeText(candidate.content())))
            .findFirst().orElse(null);
    }

    private boolean isExplicitlyCited(SourceDocument document, RuleCandidate candidate,
        List<LegalCitationExtractor.CitedLaw> citations) {
        String lawKey = lawNameStandardizer.canonicalKey(document.name());
        String articleKey = RuleNumberNormalizer.canonicalKey(candidate.number());
        return citations.stream().anyMatch(citation -> citation.lawKey().equals(lawKey)
            && !citation.articleNumber().isBlank()
            && RuleNumberNormalizer.canonicalKey(citation.articleNumber()).equals(articleKey));
    }

    private static Set<String> ruleKeys(List<RuleCandidate> candidates) {
        return candidates.stream().map(LegalBasisSearchService::ruleKey)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    private static String ruleKey(RuleCandidate candidate) {
        return normalizeName(candidate.source().sourceFile()) + "|"
            + RuleNumberNormalizer.canonicalKey(candidate.number());
    }

    private static double jaccard(Set<String> first, Set<String> second) {
        if (first.isEmpty() && second.isEmpty()) {
            return 1.0;
        }
        Set<String> union = new LinkedHashSet<>(first);
        union.addAll(second);
        Set<String> intersection = new LinkedHashSet<>(first);
        intersection.retainAll(second);
        return union.isEmpty() ? 1.0 : (double) intersection.size() / union.size();
    }

    private SearchPlan planWithConsensus(SearchRequest request,
        List<LegalCitationExtractor.CitedLaw> citations, List<String> warnings) {
        LegalBasisSearchProperties.Planner consensus = properties.getConsensus().getPlanner();
        if (!consensus.isEnabled()) {
            PlanAttempt attempt = planAttempt(request, 1);
            warnings.addAll(attempt.warnings());
            return mergePlanAttempts(request, List.of(attempt), citations, false, 1.0, warnings);
        }

        int initialAttempts = clamp(consensus.getInitialAttempts(), 1,
            Math.max(1, consensus.getMaxAttempts()));
        List<CompletableFuture<PlanAttempt>> tasks = new ArrayList<>();
        for (int attempt = 1; attempt <= initialAttempts; attempt++) {
            int attemptNumber = attempt;
            tasks.add(CompletableFuture.supplyAsync(
                () -> planAttempt(request, attemptNumber), plannerExecutor));
        }
        List<PlanAttempt> attempts = new ArrayList<>();
        tasks.forEach(task -> attempts.add(join(task)));
        double agreement = planAgreement(attempts);
        boolean thirdTriggered = shouldRunAnotherPlanAttempt(attempts, citations, agreement,
            consensus);
        if (thirdTriggered) {
            attempts.add(planAttempt(request, attempts.size() + 1));
            agreement = planAgreement(attempts);
        }
        attempts.forEach(attempt -> warnings.addAll(attempt.warnings()));
        return mergePlanAttempts(request, attempts, citations, thirdTriggered, agreement, warnings);
    }

    private PlanAttempt planAttempt(SearchRequest request, int attemptNumber) {
        List<String> attemptWarnings = new ArrayList<>();
        try {
            String raw = deepSeek.plan(plannerPrompt(request,
                properties.getConsensus().getPlanner().getAttemptCandidateTopN()));
            return new PlanAttempt(parsePlan(raw, request, attemptWarnings), attemptWarnings, true);
        } catch (RuntimeException e) {
            attemptWarnings.add("候选法规规划第 " + attemptNumber + " 次调用失败");
            log.warn("候选法规规划调用失败，attempt={}", attemptNumber, e);
            return new PlanAttempt(new SearchPlan(List.of(), List.of(request.query()),
                PlanConsensus.disabled()), attemptWarnings, false);
        }
    }

    private boolean shouldRunAnotherPlanAttempt(List<PlanAttempt> attempts,
        List<LegalCitationExtractor.CitedLaw> citations, double agreement,
        LegalBasisSearchProperties.Planner consensus) {
        if (attempts.size() >= consensus.getMaxAttempts()) {
            return false;
        }
        long successes = attempts.stream().filter(PlanAttempt::success).count();
        if (successes < attempts.size() || agreement < consensus.getAgreementThreshold()) {
            return true;
        }
        Set<String> planned = new LinkedHashSet<>();
        attempts.stream().filter(PlanAttempt::success)
            .flatMap(attempt -> attempt.plan().laws().stream())
            .map(law -> lawNameStandardizer.canonicalKey(law.name()))
            .forEach(planned::add);
        return citations.stream().map(LegalCitationExtractor.CitedLaw::lawKey)
            .anyMatch(key -> !planned.contains(key));
    }

    private double planAgreement(List<PlanAttempt> attempts) {
        List<Set<String>> sets = attempts.stream().filter(PlanAttempt::success)
            .map(attempt -> Set.copyOf(attempt.plan().laws().stream()
                .map(law -> lawNameStandardizer.canonicalKey(law.name())).toList()))
            .toList();
        if (sets.size() < 2) {
            return 0;
        }
        double total = 0;
        int pairs = 0;
        for (int left = 0; left < sets.size(); left++) {
            for (int right = left + 1; right < sets.size(); right++) {
                total += jaccard(sets.get(left), sets.get(right));
                pairs++;
            }
        }
        return pairs == 0 ? 0 : total / pairs;
    }

    private SearchPlan mergePlanAttempts(SearchRequest request, List<PlanAttempt> attempts,
        List<LegalCitationExtractor.CitedLaw> citations, boolean thirdTriggered,
        double agreement, List<String> warnings) {
        List<PlanAttempt> successful = attempts.stream().filter(PlanAttempt::success).toList();
        if (successful.isEmpty()) {
            warnings.add("所有候选法规规划调用均失败，已回退为原问题检索");
            List<PlannedLaw> pinnedCitations = citations.stream()
                .collect(java.util.stream.Collectors.toMap(
                    LegalCitationExtractor.CitedLaw::lawKey,
                    citation -> pinnedCitation(citation, attempts.size()),
                    (first, ignored) -> first, LinkedHashMap::new))
                .values().stream().toList();
            return new SearchPlan(pinnedCitations, List.of(request.query()),
                new PlanConsensus(attempts.size(), thirdTriggered, agreement, true));
        }
        if (successful.size() == 1 && properties.getConsensus().getPlanner().isEnabled()) {
            warnings.add("候选法规规划共识降级：仅一次调用成功");
        }

        Map<String, PlanVote> votes = new LinkedHashMap<>();
        for (PlanAttempt attempt : successful) {
            Set<String> seenInAttempt = new LinkedHashSet<>();
            for (PlannedLaw law : attempt.plan().laws()) {
                String key = lawNameStandardizer.canonicalKey(law.name());
                if (!seenInAttempt.add(key)) {
                    continue;
                }
                votes.computeIfAbsent(key, ignored -> new PlanVote()).add(law);
            }
        }

        Map<String, LegalCitationExtractor.CitedLaw> citedByLaw = new LinkedHashMap<>();
        citations.forEach(citation -> citedByLaw.putIfAbsent(citation.lawKey(), citation));
        int requiredVotes = successful.size() == 1 ? 1
            : Math.min(properties.getConsensus().getPlanner().getMinimumVotes(), successful.size());
        List<PlannedLaw> core = new ArrayList<>();
        for (Map.Entry<String, PlanVote> entry : votes.entrySet()) {
            boolean pinned = citedByLaw.containsKey(entry.getKey());
            PlannedLaw law = entry.getValue().toLaw(successful.size(), pinned,
                pinned ? "PINNED_CITATION" : successful.size() == 1
                    ? "SINGLE_ATTEMPT" : entry.getValue().count() >= requiredVotes
                    ? "CONSENSUS" : "SINGLETON");
            if (pinned || entry.getValue().count() >= requiredVotes) {
                core.add(law);
            }
        }
        for (Map.Entry<String, LegalCitationExtractor.CitedLaw> entry : citedByLaw.entrySet()) {
            if (!votes.containsKey(entry.getKey())) {
                LegalCitationExtractor.CitedLaw citation = entry.getValue();
                core.add(pinnedCitation(citation, successful.size()));
            }
        }

        Comparator<PlannedLaw> order = Comparator
            .comparing(PlannedLaw::pinned).reversed()
            .thenComparing(Comparator.comparingInt(PlannedLaw::voteCount).reversed())
            .thenComparingDouble(PlannedLaw::averageRank)
            .thenComparing(Comparator.comparingInt(PlannedLaw::firstPlaceCount).reversed())
            .thenComparingInt(law -> issuerPriority(law.issuer()))
            .thenComparing(law -> lawNameStandardizer.canonicalKey(law.name()));
        core.sort(order);
        long pinnedCount = core.stream().filter(PlannedLaw::pinned).count();
        int normalLimit = clamp(Math.min(properties.getCandidateDocumentTopN(),
            properties.getConsensus().getPlanner().getAttemptCandidateTopN()), 1, 3);
        int limit = Math.max(normalLimit, (int) pinnedCount);
        List<PlannedLaw> selected = core.stream().limit(limit).toList();

        List<String> queries = successful.stream()
            .flatMap(attempt -> attempt.plan().queries().stream())
            .filter(query -> query != null && !query.isBlank()).distinct().sorted().toList();
        if (queries.isEmpty()) {
            queries = List.of(request.coreQuestion().isBlank() ? request.query()
                : request.coreQuestion());
        }
        return new SearchPlan(selected, queries,
            new PlanConsensus(attempts.size(), thirdTriggered, agreement,
                successful.size() < attempts.size()));
    }

    private SearchPlan parsePlan(String raw, SearchRequest request, List<String> warnings) {
        try {
            JsonNode root = http.objectMapper().readTree(stripFence(raw));
            Map<String, PlannedLaw> laws = new LinkedHashMap<>();
            JsonNode candidateNodes = root.path("candidate_regulations");
            int maximumCandidates = clamp(properties.getConsensus().getPlanner()
                .getAttemptCandidateTopN(), 1, 3);
            Map<Integer, String> rankOwners = new LinkedHashMap<>();
            for (int index = 0; index < candidateNodes.size(); index++) {
                JsonNode node = candidateNodes.get(index);
                int rank = node.has("rank") ? node.path("rank").asInt(0) : index + 1;
                if (rank < 1 || rank > maximumCandidates) {
                    throw new IllegalArgumentException("候选法规 rank 必须在1到"
                        + maximumCandidates + "之间");
                }
                List<String> expertTypes = new ArrayList<>();
                node.path("expert_types").forEach(item -> {
                    String expertType = item.asText("").trim();
                    if (EXPERT_TYPES.contains(expertType)) {
                        expertTypes.add(expertType);
                    }
                });
                String legacyExpertType = node.path("expert_type").asText("").trim();
                if (expertTypes.isEmpty() && EXPERT_TYPES.contains(legacyExpertType)) {
                    expertTypes.add(legacyExpertType);
                }
                if (expertTypes.isEmpty()) {
                    warnings.add("已忽略专家来源非法的候选法规："
                        + node.path("name").asText(""));
                    continue;
                }
                String name = standardizeLawName(node.path("name").asText(""));
                if (name.isBlank()) {
                    continue;
                }
                List<String> aliases = new ArrayList<>();
                node.path("aliases").forEach(item -> {
                    String alias = standardizeLawName(item.asText(""));
                    if (!alias.isBlank()) {
                        aliases.add(alias);
                    }
                });
                List<String> relations = new ArrayList<>();
                node.path("candidate_relation").forEach(item -> {
                    String relation = item.asText("").trim().toUpperCase();
                    if (CANDIDATE_RELATIONS.contains(relation)) {
                        relations.add(relation);
                    }
                });
                if (relations.size() == 1 && "BACKGROUND".equals(relations.getFirst())) {
                    warnings.add("已忽略仅为背景关系的候选法规：《" + name + "》");
                    continue;
                }
                String lawKey = lawNameStandardizer.canonicalKey(name);
                String rankOwner = rankOwners.putIfAbsent(rank, lawKey);
                if (rankOwner != null && !rankOwner.equals(lawKey)) {
                    throw new IllegalArgumentException("不同候选法规不得使用相同 rank");
                }
                PlannedLaw law = new PlannedLaw(name, aliases, node.path("issuer").asText(""),
                    node.path("rule_level").asText(""), node.path("reason").asText(""),
                    rank, rank == 1 ? 1 : 0, expertTypes, relations, 1, 1,
                    "SINGLE_ATTEMPT", false);
                laws.merge(lawKey, law, this::mergePlannedLaw);
            }
            List<String> queries = new ArrayList<>();
            root.path("search_queries").forEach(item -> {
                if (!item.asText().isBlank()) {
                    queries.add(item.asText());
                }
            });
            if (queries.isEmpty()) {
                queries.add(request.coreQuestion().isBlank() ? request.query()
                    : request.coreQuestion());
            }
            List<PlannedLaw> plannedLaws = new ArrayList<>(laws.values());
            plannedLaws.sort(Comparator.comparingDouble(PlannedLaw::averageRank)
                .thenComparingInt(law -> issuerPriority(law.issuer()))
                .thenComparing(law -> lawNameStandardizer.canonicalKey(law.name())));
            if (plannedLaws.size() > maximumCandidates) {
                plannedLaws = new ArrayList<>(plannedLaws.subList(0, maximumCandidates));
            }
            return new SearchPlan(plannedLaws, queries, PlanConsensus.disabled());
        } catch (Exception e) {
            warnings.add("候选法规规划 JSON 解析失败，已回退为原问题检索");
            throw new IllegalArgumentException("候选法规规划结果无法解析", e);
        }
    }

    private List<SourceDocument> retrieveDocuments(SearchPlan plan,
        String repositoryId, List<String> warnings) {
        Map<String, SourceDocument> documents = new LinkedHashMap<>();
        int maxDocuments = Math.max(1, plan.laws().size());

        List<CompletableFuture<DocumentResult>> tasks = plan.laws().stream()
            .map(law -> CompletableFuture.supplyAsync(
                () -> download(repositoryId, law), documentExecutor))
            .toList();
        log.info("法规全文并行检索开始，lawCount={}, concurrency={}", tasks.size(),
            properties.getDocumentConcurrency());

        for (CompletableFuture<DocumentResult> task : tasks) {
            DocumentResult result = join(task);
            warnings.addAll(result.warnings());
            SourceDocument document = result.document();
            if (document != null && documents.size() < maxDocuments) {
                documents.merge(normalizeName(document.sourceFile()), document,
                    this::mergeSourceDocument);
            }
        }
        log.info("法规全文并行检索结束，lawCount={}, documentCount={}", tasks.size(),
            documents.size());
        return new ArrayList<>(documents.values());
    }

    private DocumentResult download(String repositoryId, PlannedLaw law) {
        List<String> taskWarnings = new ArrayList<>();
        List<String> candidateNames = new ArrayList<>();
        candidateNames.add(law.name());
        candidateNames.addAll(law.aliases());
        Exception lastFailure = null;
        for (String candidateName : candidateNames.stream()
            .filter(name -> name != null && !name.isBlank()).distinct().toList()) {
            try {
                LakeSearchGateway.LakeSearchFile file =
                    lakeSearch.findDocument(repositoryId, candidateName);
                if (!file.status().isBlank() && !"SUCCESS".equalsIgnoreCase(file.status())) {
                    throw new IllegalStateException(
                        "文档尚未解析成功，status=" + file.status() + "，file=" + file.name());
                }
                byte[] binary = lakeSearch.downloadDocument(file.id());
                String content = documentTextExtractor.extract(file.name(), binary);
                SourceDocument document = new SourceDocument(law.name(), law.issuer(), file.id(),
                    file.name(), content, law.reason(), law.expertTypes());
                return new DocumentResult(document, taskWarnings);
            } catch (Exception e) {
                lastFailure = e;
            }
        }
        taskWarnings.add("LakeSearch 查询或下载法规失败：《" + law.name() + "》");
        log.warn("LakeSearch 查询或下载法规失败，name={}", law.name(), lastFailure);
        return new DocumentResult(null, taskWarnings);
    }

    private <T> T join(CompletableFuture<T> task) {
        try {
            return task.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("法规并行任务执行失败", e.getCause());
        }
    }

    private List<String> articleBatches(String content) {
        int maxChars = Math.max(2000, properties.getArticleBatchMaxChars());
        List<String> articles = new ArrayList<>();
        Matcher matcher = ARTICLE_START.matcher(content);
        List<Integer> starts = new ArrayList<>();
        while (matcher.find()) {
            starts.add(matcher.start());
        }
        if (starts.isEmpty()) {
            return fixedBatches(content, maxChars);
        }
        if (starts.getFirst() > 0) {
            articles.add(content.substring(0, starts.getFirst()));
        }
        for (int index = 0; index < starts.size(); index++) {
            int end = index + 1 < starts.size() ? starts.get(index + 1) : content.length();
            articles.add(content.substring(starts.get(index), end));
        }
        List<String> batches = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String article : articles) {
            if (!current.isEmpty() && current.length() + article.length() > maxChars) {
                batches.add(current.toString());
                current.setLength(0);
            }
            if (article.length() > maxChars) {
                if (!current.isEmpty()) {
                    batches.add(current.toString());
                    current.setLength(0);
                }
                batches.addAll(fixedBatches(article, maxChars));
            } else {
                current.append(article);
            }
        }
        if (!current.isEmpty()) {
            batches.add(current.toString());
        }
        return batches;
    }

    private List<String> fixedBatches(String content, int maxChars) {
        List<String> batches = new ArrayList<>();
        for (int start = 0; start < content.length(); start += maxChars) {
            batches.add(content.substring(start, Math.min(content.length(), start + maxChars)));
        }
        return batches;
    }

    private List<RuleCandidate> parseRules(String raw, SourceDocument source,
        List<String> warnings) {
        try {
            JsonNode root = http.objectMapper().readTree(stripFence(raw));
            List<RuleCandidate> result = new ArrayList<>();
            for (JsonNode node : root.path("rules")) {
                String number = node.path("rule_number").asText("").trim();
                String content = node.path("rule_content").asText("").trim();
                if (number.isBlank() || content.isBlank()) {
                    continue;
                }
                result.add(new RuleCandidate(source, number, content,
                    node.path("match_description").asText(""),
                    clamp(node.path("relevance_score").asInt(0), 1, 5),
                    enumValue(node.path("article_relation").asText("UNKNOWN"),
                        ARTICLE_RELATIONS),
                    enumValue(node.path("conclusion_effect").asText("UNKNOWN"),
                        CONCLUSION_EFFECTS),
                    1, 1, "SINGLE_ATTEMPT"));
            }
            return result;
        } catch (Exception e) {
            warnings.add("DeepSeek-Flash 条文分析结果解析失败：《" + source.name() + "》");
            throw new IllegalArgumentException("条文提取结果无法解析", e);
        }
    }

    private List<Map<String, Object>> validateRankAndMap(List<RuleCandidate> candidates, int topN,
        List<String> warnings) {
        Set<String> seen = new LinkedHashSet<>();
        List<RuleCandidate> valid = new ArrayList<>(candidates.stream()
            .filter(item -> item.score() >= properties.getMinimumRelevanceScore())
            //.filter(item -> ARTICLE_NUMBER.matcher(item.number()).find())
            .filter(item -> {
                if (!properties.isFilterUnverifiedRules()) {
                    return true;
                }
                SourceMatch sourceMatch = matchSource(item.source().content(), item.content());
                if (sourceMatch == SourceMatch.ORDERED_CLAUSES) {
                    warnings.add("模型输出仅通过分段顺序匹配定位，建议复核："
                        + item.source().name() + item.number());
                } else if (sourceMatch == SourceMatch.NOT_FOUND) {
                    warnings.add("已剔除无法在原文中定位的模型输出："
                        + item.source().name() + item.number());
                }
                return sourceMatch != SourceMatch.NOT_FOUND;
            })
            .sorted(Comparator
                .comparingInt((RuleCandidate item) -> issuerPriority(item.source().issuer()))
                .thenComparing(Comparator.comparingInt(RuleCandidate::score).reversed())
                .thenComparing(Comparator.comparingInt(RuleCandidate::voteCount).reversed())
                .thenComparing(item -> normalizeName(item.source().name()))
                .thenComparing(item -> RuleNumberNormalizer.canonicalKey(item.number()))
                .thenComparing(item -> normalizeText(item.content())))
            .filter(item -> seen.add(normalizeName(item.source().name()) + "|"
                + RuleNumberNormalizer.canonicalKey(item.number())))
            .limit(clamp(topN, 1, 20))
            .toList());
        sortRulesForDisplay(valid);

        List<Map<String, Object>> rules = new ArrayList<>();
        for (int index = 0; index < valid.size(); index++) {
            RuleCandidate item = valid.get(index);
            Map<String, Object> rule = new LinkedHashMap<>();
            rule.put("rule_id", "R-%03d".formatted(index + 1));
            rule.put("rule_name", item.source().name());
            rule.put("rule_number", item.number());
            rule.put("rule_content", item.content());
            rule.put("rule_url", documentPreviewUrl(item.source()));
            rule.put("issuer", item.source().issuer());
            rule.put("expert_type", item.source().expertTypes().isEmpty()
                ? "explicit_citation" : item.source().expertTypes().getFirst());
            rule.put("expert_types", item.source().expertTypes());
            rule.put("match_description", item.description());
            rule.put("relevance_score", item.score());
            rule.put("article_relation", item.articleRelation());
            rule.put("conclusion_effect", item.conclusionEffect());
            rule.put("consensus_vote_count", item.voteCount());
            rule.put("consensus_attempt_count", item.attemptCount());
            rule.put("consensus_status", item.consensusStatus());
            rule.put("source_file", item.source().sourceFile());
            if (properties.isFilterUnverifiedRules()) {
                SourceMatch sourceMatch = matchSource(item.source().content(), item.content());
                rule.put("source_verified", sourceMatch != SourceMatch.NOT_FOUND);
                rule.put("source_match_type", sourceMatch.value());
            }
            rules.add(rule);
        }
        return rules;
    }

    private String documentPreviewUrl(SourceDocument source) {
        return UriComponentsBuilder.fromUriString(properties.getDocumentPreviewUrl())
            .queryParam("url", source.fileId())
            .queryParam("title", source.sourceFile())
            .queryParam("type", REGULATION_DOCUMENT_TYPE)
            .build()
            .encode()
            .toUriString();
    }

    private static void sortRulesForDisplay(List<RuleCandidate> rules) {
        Map<String, Integer> lawOrder = new LinkedHashMap<>();
        for (RuleCandidate rule : rules) {
            lawOrder.computeIfAbsent(normalizeName(rule.source().name()),
                ignored -> lawOrder.size());
        }
        rules.sort(Comparator
            .comparingInt((RuleCandidate rule) -> issuerPriority(rule.source().issuer()))
            .thenComparingInt(rule ->
                lawOrder.get(normalizeName(rule.source().name())))
            .thenComparing(rule -> articleOrder(rule.number())));
    }

    private static int issuerPriority(String issuer) {
        return SHENZHEN_STOCK_EXCHANGE.equals(normalizeText(issuer)) ? 0 : 1;
    }

    private static int expertPriority(String expertType) {
        return switch (expertType) {
            case "exchange_rules" -> 0;
            case "securities_compliance" -> 1;
            case "laws_and_regulations" -> 2;
            default -> 3;
        };
    }

    private static ArticleOrder articleOrder(String ruleNumber) {
        Matcher matcher = ARTICLE_NUMBER.matcher(ruleNumber);
        if (!matcher.find()) {
            return new ArticleOrder(Long.MAX_VALUE, Long.MAX_VALUE, normalizeText(ruleNumber));
        }
        long article = chineseNumberValue(matcher.group(1));
        long subArticle = matcher.group(2) == null ? -1 : chineseNumberValue(matcher.group(2));
        return new ArticleOrder(article, subArticle, normalizeText(ruleNumber));
    }

    private static long chineseNumberValue(String value) {
        if (value.chars().allMatch(Character::isDigit)) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                return Long.MAX_VALUE;
            }
        }

        long total = 0;
        long section = 0;
        long number = 0;
        boolean accumulatingDigits = false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            int digit = chineseDigit(character);
            if (digit >= 0) {
                number = accumulatingDigits ? number * 10 + digit : digit;
                accumulatingDigits = true;
                continue;
            }

            long unit = chineseUnit(character);
            if (unit < 10_000) {
                section += (number == 0 ? 1 : number) * unit;
            } else {
                section += number;
                total += (section == 0 ? 1 : section) * unit;
                section = 0;
            }
            number = 0;
            accumulatingDigits = false;
        }
        return total + section + number;
    }

    private static int chineseDigit(char value) {
        return switch (value) {
            case '零', '〇' -> 0;
            case '一' -> 1;
            case '二', '两' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> Character.isDigit(value) ? Character.digit(value, 10) : -1;
        };
    }

    private static long chineseUnit(char value) {
        return switch (value) {
            case '十' -> 10;
            case '百' -> 100;
            case '千' -> 1_000;
            case '万' -> 10_000;
            case '亿' -> 100_000_000;
            default -> throw new IllegalArgumentException("不支持的中文数字单位：" + value);
        };
    }

    private Map<String, Object> result(SearchRequest request, SearchPlan plan,
        List<Map<String, Object>> rules, List<String> warnings, String summaryText,
        ExtractionConsensus extractionConsensus) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("summary", summaryText);
        summary.put("keywords", plan.queries());
        summary.put("candidate_regulations", plan.laws().stream().map(law -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", law.name());
            item.put("aliases", law.aliases());
            item.put("issuer", law.issuer());
            item.put("rule_level", law.level());
            item.put("reason", law.reason());
            item.put("expert_type", law.expertTypes().isEmpty()
                ? "explicit_citation" : law.expertTypes().getFirst());
            item.put("expert_types", law.expertTypes());
            item.put("candidate_relations", law.candidateRelations());
            item.put("vote_count", law.voteCount());
            item.put("average_rank", law.averageRank());
            item.put("first_place_count", law.firstPlaceCount());
            item.put("attempt_count", law.attemptCount());
            item.put("selection_status", law.selectionStatus());
            item.put("pinned", law.pinned());
            return item;
        }).toList());
        Map<String, Object> consensus = new LinkedHashMap<>();
        consensus.put("planner_attempt_count", plan.consensus().attemptCount());
        consensus.put("planner_third_attempt_triggered", plan.consensus().thirdAttemptTriggered());
        consensus.put("planner_agreement", plan.consensus().agreement());
        consensus.put("planner_degraded", plan.consensus().degraded());
        consensus.put("extractor_total_attempts", extractionConsensus.totalAttempts());
        consensus.put("extractor_third_attempt_batches",
            extractionConsensus.thirdAttemptBatches());
        summary.put("consensus", consensus);
        summary.put("official_sources_only", true);
        summary.put("time_basis", "本工具未接收行为时间，法规版本及效力状态待核实");
        summary.put("warnings", List.copyOf(new LinkedHashSet<>(warnings)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schema_version", "1.2");
        result.put("generated_at", OffsetDateTime.now().toString());
        result.put("search_summary", summary);
        result.put("rule_list", rules);
        return result;
    }

    private String plannerPrompt(SearchRequest request, int candidateTopN) {
        return promptTemplates.plannerPrompt(
            candidateTopN, request.query(), request.coreQuestion(),
            request.entities(), request.keyFacts());
    }

    private String extractorPrompt(SearchRequest request, SourceDocument document, String content) {
        return promptTemplates.extractorPrompt(
            request.query(), request.coreQuestion(), request.entities(), request.keyFacts(),
            document.name(),
            String.join(",", document.expertTypes()), content);
    }

    private String repositoryId() {
        if (properties.getRepositoryId() != null && !properties.getRepositoryId().isBlank()) {
            return properties.getRepositoryId();
        }
        String fallback = lawProperties.getLakeSearch().getRagRepositoryId();
        if (fallback == null || fallback.isBlank()) {
            throw new IllegalStateException("法规 LakeSearch repository-id 未配置");
        }
        return fallback;
    }

    private static String stripFence(String value) {
        return value == null ? ""
            : value.trim().replaceFirst("^```(?:json)?\\s*", "")
                .replaceFirst("\\s*```$", "");
    }

    private static String normalizeText(String value) {
        if (value == null) {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC);
        normalized = PAGE_NUMBER_LINE.matcher(normalized).replaceAll("");
        return normalized
            .replace("\u00A0", "")
            .replace("\u200B", "")
            .replace("\uFEFF", "")
            .replaceAll("[\\s\\p{Z}]+", "")
            .replace('(', '（')
            .replace(')', '）')
            .replace(':', '：')
            .replace(';', '；')
            .replace(',', '，')
            .replace('“', '"')
            .replace('”', '"');
    }

    private static SourceMatch matchSource(String sourceContent, String modelContent) {
        String source = normalizeText(sourceContent);
        String target = normalizeText(modelContent);
        if (source.isBlank() || target.isBlank()) {
            return SourceMatch.NOT_FOUND;
        }
        if (source.contains(target)) {
            return SourceMatch.EXACT;
        }

        List<String> clauses = CLAUSE_BOUNDARY.splitAsStream(target)
            .map(String::trim)
            .filter(clause -> clause.length() >= MIN_MATCH_CLAUSE_LENGTH)
            .toList();
        if (clauses.size() < 2) {
            return SourceMatch.NOT_FOUND;
        }

        int searchFrom = 0;
        int matchedLength = 0;
        int totalLength = clauses.stream().mapToInt(String::length).sum();
        for (String clause : clauses) {
            int position = source.indexOf(clause, searchFrom);
            if (position >= 0) {
                matchedLength += clause.length();
                searchFrom = position + clause.length();
            }
        }
        double matchRatio = totalLength == 0 ? 0 : (double) matchedLength / totalLength;
        return matchRatio >= ORDERED_CLAUSE_MATCH_THRESHOLD
            ? SourceMatch.ORDERED_CLAUSES
            : SourceMatch.NOT_FOUND;
    }

    private String standardizeLawName(String value) {
        String input = value == null ? "" : value.trim();
        String output = lawNameStandardizer.standardize(input);
        return output == null ? "" : output.trim();
    }

    private static PlannedLaw pinnedCitation(LegalCitationExtractor.CitedLaw citation,
        int attemptCount) {
        return new PlannedLaw(citation.name(), List.of(), "", "",
            "用户在问题中明确引用，强制进入原文核查", 0, 0, List.of(),
            List.of("EXPLICIT_CITATION"), 0, attemptCount,
            "PINNED_CITATION", true);
    }

    private PlannedLaw mergePlannedLaw(PlannedLaw first, PlannedLaw second) {
        return new PlannedLaw(
            first.name(),
            mergeValues(first.aliases(), second.aliases()),
            firstNonBlank(first.issuer(), second.issuer()),
            firstNonBlank(first.level(), second.level()),
            mergeReason(first.reason(), second.reason()),
            Math.min(first.averageRank(), second.averageRank()),
            Math.max(first.firstPlaceCount(), second.firstPlaceCount()),
            mergeValues(first.expertTypes(), second.expertTypes()),
            mergeValues(first.candidateRelations(), second.candidateRelations()),
            1, 1, "SINGLE_ATTEMPT", false);
    }

    private SourceDocument mergeSourceDocument(SourceDocument first, SourceDocument second) {
        return new SourceDocument(
            first.name(),
            firstNonBlank(first.issuer(), second.issuer()),
            first.fileId(),
            first.sourceFile(),
            first.content(),
            mergeReason(first.reason(), second.reason()),
            mergeValues(first.expertTypes(), second.expertTypes()));
    }

    private static List<String> mergeValues(List<String> first, List<String> second) {
        LinkedHashSet<String> values = new LinkedHashSet<>(first);
        values.addAll(second);
        return List.copyOf(values);
    }

    private static String mergeReason(String first, String second) {
        if (first == null || first.isBlank()) {
            return second == null ? "" : second;
        }
        if (second == null || second.isBlank() || first.equals(second)) {
            return first;
        }
        return first + "；" + second;
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? (second == null ? "" : second) : first;
    }

    private static String normalizeName(String value) {
        return normalizeText(value).replaceAll(
            "\\.(doc|docx|pdf|txt|ofd|md)$", "");
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String enumValue(String value, Set<String> allowed) {
        String normalized = value == null ? "UNKNOWN" : value.trim().toUpperCase();
        return allowed.contains(normalized) ? normalized : "UNKNOWN";
    }

    private static final class PlanVote {
        private final List<PlannedLaw> laws = new ArrayList<>();

        private void add(PlannedLaw law) {
            laws.add(law);
        }

        private int count() {
            return laws.size();
        }

        private PlannedLaw toLaw(int attemptCount, boolean pinned, String status) {
            PlannedLaw first = laws.getFirst();
            List<String> aliases = laws.stream().flatMap(law -> law.aliases().stream())
                .distinct().sorted().toList();
            List<String> expertTypes = laws.stream().flatMap(law -> law.expertTypes().stream())
                .distinct().sorted(Comparator.comparingInt(LegalBasisSearchService::expertPriority)
                    .thenComparing(Comparator.naturalOrder())).toList();
            List<String> relations = laws.stream()
                .flatMap(law -> law.candidateRelations().stream()).distinct().sorted().toList();
            String reasons = laws.stream().map(PlannedLaw::reason)
                .filter(reason -> reason != null && !reason.isBlank()).distinct().sorted()
                .reduce((left, right) -> left + "；" + right).orElse("");
            double averageRank = laws.stream().mapToDouble(PlannedLaw::averageRank)
                .average().orElse(Double.MAX_VALUE);
            int firstPlaceCount = (int) laws.stream()
                .filter(law -> law.averageRank() == 1).count();
            return new PlannedLaw(first.name(), aliases,
                laws.stream().map(PlannedLaw::issuer).filter(value -> !value.isBlank())
                    .findFirst().orElse(""),
                laws.stream().map(PlannedLaw::level).filter(value -> !value.isBlank())
                    .findFirst().orElse(""),
                reasons, averageRank, firstPlaceCount, expertTypes, relations, count(),
                attemptCount, status, pinned);
        }
    }

    private static final class RuleVote {
        private final List<RuleCandidate> rules = new ArrayList<>();

        private void add(RuleCandidate rule) {
            rules.add(rule);
        }

        private int count() {
            return rules.size();
        }

        private RuleCandidate representative() {
            return rules.stream().sorted(Comparator
                    .comparingInt((RuleCandidate rule) -> normalizeText(rule.content()).length())
                    .reversed().thenComparing(rule -> normalizeText(rule.content())))
                .findFirst().orElseThrow();
        }

        private RuleCandidate toRule(int attemptCount, String status) {
            RuleCandidate representative = representative();
            List<Integer> scores = rules.stream().map(RuleCandidate::score).sorted().toList();
            int median = scores.get(scores.size() / 2);
            return new RuleCandidate(representative.source(), representative.number(),
                representative.content(), representative.description(), median,
                mostFrequent(rules.stream().map(RuleCandidate::articleRelation).toList()),
                mostFrequent(rules.stream().map(RuleCandidate::conclusionEffect).toList()),
                count(), attemptCount, status);
        }

        private static String mostFrequent(List<String> values) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            values.forEach(value -> counts.merge(value, 1, Integer::sum));
            return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey).findFirst().orElse("UNKNOWN");
        }
    }

    private record PlannedLaw(String name, List<String> aliases, String issuer, String level,
                              String reason, double averageRank, int firstPlaceCount,
                              List<String> expertTypes, List<String> candidateRelations,
                              int voteCount, int attemptCount, String selectionStatus,
                              boolean pinned) {
    }

    private record SearchPlan(List<PlannedLaw> laws, List<String> queries,
                              PlanConsensus consensus) {
    }

    private record PlanConsensus(int attemptCount, boolean thirdAttemptTriggered,
                                 double agreement, boolean degraded) {
        private static PlanConsensus disabled() {
            return new PlanConsensus(1, false, 1.0, false);
        }
    }

    private record PlanAttempt(SearchPlan plan, List<String> warnings, boolean success) {
    }

    private record SourceDocument(String name, String issuer, String fileId, String sourceFile,
                                  String content, String reason, List<String> expertTypes) {
    }

    private record DocumentResult(SourceDocument document, List<String> warnings) {
    }

    private record RuleCandidate(SourceDocument source, String number, String content,
                                 String description, int score, String articleRelation,
                                 String conclusionEffect, int voteCount, int attemptCount,
                                 String consensusStatus) {
    }

    private record ArticleOrder(long article, long subArticle, String original)
        implements Comparable<ArticleOrder> {
        @Override
        public int compareTo(ArticleOrder other) {
            int result = Long.compare(article, other.article);
            if (result == 0) {
                result = Long.compare(subArticle, other.subArticle);
            }
            return result == 0 ? original.compareTo(other.original) : result;
        }
    }

    private record ExtractionResult(List<RuleCandidate> candidates, List<String> warnings,
                                    int attemptCount, boolean thirdAttemptTriggered,
                                    boolean success) {
    }

    private record ExtractionConsensus(int totalAttempts, int thirdAttemptBatches) {
        private static ExtractionConsensus empty() {
            return new ExtractionConsensus(0, 0);
        }
    }

    private record ExtractionOutcome(List<RuleCandidate> candidates,
                                     ExtractionConsensus consensus) {
    }

    private enum SourceMatch {
        EXACT("exact"),
        ORDERED_CLAUSES("ordered_clauses"),
        NOT_FOUND("not_found");

        private final String value;

        SourceMatch(String value) {
            this.value = value;
        }

        private String value() {
            return value;
        }
    }
}
