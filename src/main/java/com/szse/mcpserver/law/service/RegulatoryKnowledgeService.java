package com.szse.mcpserver.law.service;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import com.szse.mcpserver.law.gateway.LakeSearchGateway;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LawModels.QueryChunks;
import com.szse.mcpserver.law.model.LawModels.QueryMemory;
import com.szse.mcpserver.law.model.LawModels.QueryRequest;
import com.szse.mcpserver.law.model.LawModels.QueryResult;
import com.szse.mcpserver.law.model.LawModels.TaggedQuery;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Slf4j
public class RegulatoryKnowledgeService {
    private final LawKnowledgeProperties properties;
    private final OrganizationExtractor organizationExtractor;
    private final LakeSearchGateway lakeSearch;
    private final LawHttpClient http;
    private final Executor lawSearchExecutor;

    public RegulatoryKnowledgeService(LawKnowledgeProperties properties,
        OrganizationExtractor organizationExtractor, LakeSearchGateway lakeSearch,
        LawHttpClient http, @Qualifier("lawSearchExecutor") Executor lawSearchExecutor) {
        this.properties = properties;
        this.organizationExtractor = organizationExtractor;
        this.lakeSearch = lakeSearch;
        this.http = http;
        this.lawSearchExecutor = lawSearchExecutor;
    }

    /**
     * Java 等价实现 main_stream.NewRAGFramework.query。
     */
    public QueryResult query(QueryRequest request) {
        LawKnowledgeProperties.LakeSearch lake = properties.getLakeSearch();
        return query(request,
            new KnowledgeRepository(lake.getRagRepositoryId(), lake.getUsername(),
                lake.getPassword(), false), "法规知识库");
    }

    public QueryResult queryJournal(QueryRequest request) {
        LawKnowledgeProperties.JournalKnowledge journal = properties.getJournalKnowledge();
        validateJournalConfiguration(journal);
        return query(request,
            new KnowledgeRepository(journal.getRepositoryId(), journal.getUsername(),
                journal.getPassword(), true), "期刊知识库");
    }

    private QueryResult query(QueryRequest request, KnowledgeRepository repository,
        String knowledgeBaseName) {
        if (request.query().isBlank()) {
            throw new IllegalArgumentException("query 不能为空");
        }
        QueryMemory memory = new QueryMemory(request.query());
        try {
            return ordinaryQuestionBranch(request, memory, repository);
        } catch (Exception e) {
            log.error("{} query 最终异常，query={}", knowledgeBaseName, request.query(), e);
            log.error("【{}查询】最终异常，query={}，error={}", knowledgeBaseName, request.query(),
                e.getMessage(), e);
            throw new IllegalStateException("服务异常不可用，请联系系统管理员！", e);
        }
    }

    private void validateJournalConfiguration(
        LawKnowledgeProperties.JournalKnowledge journal) {
        if (journal.getUsername() == null || journal.getUsername().isBlank()
            || journal.getPassword() == null || journal.getPassword().isBlank()
            || journal.getRepositoryId() == null || journal.getRepositoryId().isBlank()) {
            throw new IllegalStateException(
                "期刊知识库配置不完整，请配置 username、password 和 repository-id");
        }
    }

    private QueryResult ordinaryQuestionBranch(QueryRequest request, QueryMemory memory,
        KnowledgeRepository repository) {
        List<String> subQueries = new ArrayList<>();

        log.info("1、问题切片开始，query={}", request.query());
        log.info("【法规问答】1、原始问题={}，所选法规来源={}，问题分解开始", request.query(),
            request.tags());

        // 暂时不使用大模型分解问题，直接使用输入的问题查询
        subQueries.add(request.query());

        memory.subQueries().addAll(subQueries);

        log.info("2、提取每个子问题的合法机构名称开始");
        List<TaggedQuery> taggedQueries = organizationExtractor.tagAll(request.query(), subQueries);
        memory.taggedQueries().addAll(taggedQueries);
        log.info("【法规问答】2、提取每个子问题及机构：{}", taggedQueries);

        List<String> effectiveTags = new ArrayList<>(request.tags());
        List<String> extractedTags = taggedQueries.stream().flatMap(item -> item.tags().stream())
            .distinct().toList();
        if (!extractedTags.isEmpty()) {
            effectiveTags = new ArrayList<>(extractedTags);
        }
        log.info("问题中的提取标签={}，最终检索标签={}", extractedTags, effectiveTags);

        log.info("【法规问答】3、并行检索 LakeSearch 知识库开始");
        List<QueryChunks> queryChunks = searchAllWithRetry(taggedQueries, effectiveTags, true,
            repository);
        memory.subQueryChunks().addAll(queryChunks);
        log.info("3、异步 RAG 结束，结果={}", queryChunks);

        log.info("4、检索后处理开始，输入={}", queryChunks);
        List<Map<String, Object>> allChunks = postProcess(queryChunks, memory, effectiveTags,
            repository);
        log.info("【法规问答】4、多路检索结果合并、去重、排序完成，片段数={}", allChunks.size());
        if (allChunks.isEmpty()) {
            log.info("【法规问答】未找到问题的直接规定，query={}", request.query());
            return new QueryResult(6, http.writeJson(subQueries), "question_answer", subQueries);
        }

        List<Map<String, Object>> correlated = allChunks;
        if (properties.getLakeSearch().isCorrelatedContextEnabled()) {
            log.info("5、关联片段（上下文补全）开始，片段数={}", allChunks.size());
            try {
                correlated = getCorrelatedContext(allChunks, repository, 2000);
            } catch (Exception e) {
                log.error("获取关联片段失败，保留原检索片段", e);
            }
        } else {
            log.info("5、关联片段（上下文补全）已关闭，直接使用原检索片段，片段数={}",
                allChunks.size());
        }
        memory.allChunks().addAll(correlated);
        log.info("【法规问答】5、上下文补全完成，片段数={}", correlated.size());

        List<Map<String, Object>> cleaned = cleanChunks(correlated);
        memory.correlatedChunks().addAll(cleaned);
        log.info("【法规问答】6、片段数据清洗结束，片段数={}", cleaned.size());

        String answer = http.writeJson(cleaned);
        log.info("【法规问答】7、结果生成结束");
        return new QueryResult(0, answer, "question_answer", subQueries);
    }

    private List<QueryChunks> searchAllWithRetry(List<TaggedQuery> taggedQueries, List<String> tags,
        boolean includeDefaults, KnowledgeRepository repository) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= Math.max(1, properties.getRetryCount()); attempt++) {
            try {
                int subTopN = Math.max(10, 30 / Math.max(1, taggedQueries.size()));
                List<CompletableFuture<QueryChunks>> tasks = taggedQueries.stream().map(
                    tagged -> CompletableFuture.supplyAsync(() -> new QueryChunks(tagged.query(),
                            search(tagged, tags, repository, subTopN, includeDefaults)),
                        lawSearchExecutor)).toList();
                return tasks.stream().map(CompletableFuture::join).toList();
            } catch (RuntimeException e) {
                last = e;
                log.error("RAG 并行搜索异常，attempt={}/{}", attempt, properties.getRetryCount(), e);
                log.error("【法规问答】RAG 并行搜索异常，attempt={}，error={}", attempt,
                    e.getMessage());
            }
        }
        throw last == null ? new IllegalStateException("RAG 并行搜索失败") : last;
    }

    private List<Map<String, Object>> postProcess(List<QueryChunks> queryChunks, QueryMemory memory,
        List<String> tags, KnowledgeRepository repository) {
        if (queryChunks.isEmpty()) {
            return List.of();
        }
        int subTopN = Math.max(10, 30 / queryChunks.size());
        List<Map<String, Object>> total = new ArrayList<>(memory.allChunks());
        for (QueryChunks result : queryChunks) {
            total.addAll(result.chunks().subList(0, Math.min(subTopN, result.chunks().size())));
        }
        long szseCount = total.stream()
            .filter(chunk -> stringList(chunk.get("tags")).contains("深圳证券交易所")).count();
        log.info("TOP30 中深交所片段个数={}", szseCount);

        List<Map<String, Object>> supplemental = new ArrayList<>();
        if (tags.contains("深圳证券交易所")) {
            TaggedQuery original = new TaggedQuery(memory.originalQuery(), List.of());
            List<Map<String, Object>> secondRoute = search(original,
                List.of("深圳证券交易所"), repository, 30, false);
            Map<String, Integer> titleCounts = new LinkedHashMap<>();
            for (Map<String, Object> chunk : secondRoute) {
                String title = string(chunk.get("title"));
                int count = titleCounts.getOrDefault(title, 0);
                if (count < 2 && supplemental.size() < 20) {
                    supplemental.add(chunk);
                    titleCounts.put(title, count + 1);
                }
            }
            memory.subQueryChunks().add(new QueryChunks(memory.originalQuery(), supplemental));
            log.info("深交所第二路检索完成，原始数={}，补充数={}", secondRoute.size(),
                supplemental.size());
        }

        total.sort(Comparator.comparingDouble(this::score).reversed());
        List<Map<String, Object>> filtered = new ArrayList<>();
        if (!total.isEmpty() && score(total.getFirst()) > 0.5) {
            total.stream().filter(chunk -> score(chunk) > 0.05).forEach(filtered::add);
        } else {
            filtered.addAll(total);
        }
        filtered.addAll(supplemental);
        filtered.sort(Comparator.comparingDouble(this::score).reversed());

        Set<String> seen = new LinkedHashSet<>();
        List<Map<String, Object>> unique = new ArrayList<>();
        for (Map<String, Object> chunk : filtered) {
            if (seen.add(string(chunk.get("content")))) {
                unique.add(chunk);
            }
        }
        memory.allChunks().clear();
        memory.allChunks().addAll(unique);
        log.info("检索后处理完成，合并数={}，去重后数={}", filtered.size(), unique.size());
        return unique;
    }

    private List<Map<String, Object>> cleanChunks(List<Map<String, Object>> chunks) {
        List<Map<String, Object>> cleaned = new ArrayList<>();
        if (chunks.isEmpty()) {
            return cleaned;
        }

        for (Map<String, Object> chunk : chunks) {
            Map<String, Object> item = new LinkedHashMap<>();
            String title = string(chunk.get("title"));
            String content = string(chunk.get("content"));
            if (title.contains("深圳证券交易所法规问答FAQ文档")) {
                String subtitle = lastLine(string(chunk.get("subtitle")));
                if (content.startsWith("根据：")) {
                    String[] parts = content.split("\\R", 2);
                    title = trimFaqTitle(parts[0].substring(3));
                    content = subtitle + (parts.length > 1 ? parts[1].replaceFirst("^回答：", "")
                        : "");
                } else {
                    content = subtitle + content;
                }
            } else {
                title = title.replaceAll("\\d+_|\\.[a-zA-Z]+|_\\d+", "");
                if (!(title.startsWith("《") && title.endsWith("》"))) {
                    title = "《" + title + "》";
                }
                content = string(chunk.getOrDefault("extended_content", content));
            }
            item.put("title", title);
            item.put("content", content.replace('\u3000', ' ').stripTrailing());
            item.put("tags", stringList(chunk.get("tags")));
            item.put("fileId", string(chunk.get("file_id")));
            item.put("fileName", string(chunk.get("fileName")));
            cleaned.add(item);
        }

        Set<String> seen = new LinkedHashSet<>();
        return cleaned.stream().filter(item -> seen.add(string(item.get("content"))))
            .sorted(Comparator.comparing(item -> string(item.get("title")))).toList();
    }

    private String trimFaqTitle(String title) {
        if (title.contains("》") && title.length() > title.lastIndexOf('》') + 1) {
            Matcher join = Pattern.compile("(和|与|及) 《").matcher(title);
            if (title.chars().filter(ch -> ch == '》').count() > 1 && join.find()) {
                title = title.substring(0, join.start());
            }
            title = title.substring(0, title.lastIndexOf('》') + 1);
        }
        return title;
    }

    private String lastLine(String value) {
        int index = value.indexOf('\n');
        return index < 0 ? value : value.substring(index + 1);
    }

    private double score(Map<String, Object> chunk) {
        Object value = chunk.get("score");
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(string(value));
        } catch (Exception e) {
            return 0;
        }
    }

    private List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(this::string).toList();
    }

    private String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private List<Map<String, Object>> search(TaggedQuery taggedQuery, List<String> tags,
        KnowledgeRepository repository, int topN, boolean includeDefaults) {
        if (!repository.customCredentials()) {
            return lakeSearch.search(taggedQuery, tags, repository.repositoryId(), topN,
                includeDefaults);
        }
        return lakeSearch.search(taggedQuery, tags, repository.repositoryId(), topN,
            includeDefaults, http.lakeHeaders(repository.username(), repository.password()));
    }

    private List<Map<String, Object>> getCorrelatedContext(
        List<Map<String, Object>> chunks, KnowledgeRepository repository, int contextLimit) {
        if (!repository.customCredentials()) {
            return lakeSearch.getCorrelatedContext(chunks, repository.repositoryId(),
                contextLimit);
        }
        return lakeSearch.getCorrelatedContext(chunks, repository.repositoryId(), contextLimit,
            http.lakeHeaders(repository.username(), repository.password()));
    }

    private record KnowledgeRepository(
        String repositoryId, String username, String password, boolean customCredentials) {
    }
}
