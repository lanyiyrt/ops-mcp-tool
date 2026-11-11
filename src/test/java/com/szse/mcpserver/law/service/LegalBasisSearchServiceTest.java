package com.szse.mcpserver.law.service;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import com.szse.mcpserver.config.LegalBasisSearchProperties;
import com.szse.mcpserver.law.gateway.DeepSeekGateway;
import com.szse.mcpserver.law.gateway.LakeSearchGateway;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LegalBasisModels.SearchRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LegalBasisSearchServiceTest {
    @Mock DeepSeekGateway deepSeek;
    @Mock LakeSearchGateway lakeSearch;
    @Mock LegalDocumentTextExtractor documentTextExtractor;
    @Mock LawHttpClient http;

    private LegalBasisSearchService service;
    private LegalBasisSearchProperties properties;
    private ExecutorService documentExecutor;
    private ExecutorService extractorExecutor;
    private ExecutorService extractorAttemptExecutor;

    @AfterEach
    void tearDown() {
        if (documentExecutor != null) {
            documentExecutor.shutdownNow();
        }
        if (extractorExecutor != null) {
            extractorExecutor.shutdownNow();
        }
        if (extractorAttemptExecutor != null) {
            extractorAttemptExecutor.shutdownNow();
        }
    }

    @BeforeEach
    void setUp() {
        properties = new LegalBasisSearchProperties();
        properties.setCandidateDocumentTopN(3);
        properties.setArticleBatchMaxChars(4000);
        properties.getConsensus().getPlanner().setEnabled(false);
        properties.getConsensus().getExtractor().setEnabled(false);
        LawKnowledgeProperties lawProperties = new LawKnowledgeProperties();
        lawProperties.getLakeSearch().setRagRepositoryId("law-repo");
        when(http.objectMapper()).thenReturn(JsonMapper.builder().build());
        LawNameStandardizer lawNameStandardizer = new LawNameStandardizer();
        service = new LegalBasisSearchService(properties, lawProperties, deepSeek, lakeSearch,
            documentTextExtractor, lawNameStandardizer,
            new LegalCitationExtractor(lawNameStandardizer),
            new LegalBasisPromptTemplates(), http, Runnable::run, Runnable::run, Runnable::run,
            Runnable::run);
    }

    @Test
    void plansDownloadsExtractsAndVerifiesRuleAgainstSource() {
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[
              {
                "expert_type":"securities_compliance",
                "name":"上市公司信息披露管理办法",
                "aliases":[],
                "issuer":"中国证券监督管理委员会",
                "rule_level":"部门规章",
                "reason":"规定信息披露义务",
                "confidence":0.95
              },
              {
                "expert_type":"laws_and_regulations",
                "name":"上市公司信息披露管理办法",
                "aliases":["信息披露管理办法"],
                "issuer":"中国证券监督管理委员会",
                "rule_level":"部门规章",
                "reason":"涉及上市公司法定义务",
                "confidence":0.80
              }
            ],"search_queries":["上市公司 重大诉讼 信息披露"]}
            """);
        String source = "上市公司信息披露管理办法\n第一条 上市公司发生重大诉讼，应当及时披露。";
        byte[] downloaded = "docx-binary".getBytes();
        when(lakeSearch.findDocument("law-repo", "上市公司信息披露管理办法"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-1", "上市公司信息披露管理办法.docx", "docx", "SUCCESS", 11, 1));
        when(lakeSearch.downloadDocument("file-1")).thenReturn(downloaded);
        when(documentTextExtractor.extract("上市公司信息披露管理办法.docx", downloaded))
            .thenReturn(source);
        when(deepSeek.extract(any())).thenReturn("""
            {"rules":[{
              "rule_number":"第一条",
              "rule_content":"第一条 上市公司发生重大诉讼，应当及时披露。",
              "match_description":"直接规定重大诉讼披露义务",
              "relevance_score":5
            }]}
            """);

        Map<String, Object> result = service.search(request());

        assertThat(result).containsEntry("schema_version", "1.2");
        List<?> rules = (List<?>) result.get("rule_list");
        assertThat(rules).hasSize(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> rule = (Map<String, Object>) rules.getFirst();
        assertThat(rule)
            .containsEntry("rule_number", "第一条")
            .containsEntry("rule_url", "http://lawqa.sscctest.com/lawqa/document-preview"
                + "?url=file-1&title=%E4%B8%8A%E5%B8%82%E5%85%AC%E5%8F%B8%E4%BF%A1%E6%81%AF"
                + "%E6%8A%AB%E9%9C%B2%E7%AE%A1%E7%90%86%E5%8A%9E%E6%B3%95.docx&type=0")
            .containsEntry("expert_type", "securities_compliance")
            .containsEntry("expert_types",
                List.of("securities_compliance", "laws_and_regulations"))
            .containsEntry("source_verified", true)
            .containsEntry("source_file", "上市公司信息披露管理办法.docx")
            .doesNotContainKeys(
                "document_number", "publish_date", "effective_date", "validity_status");
        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        List<?> plannedLaws = (List<?>) summary.get("candidate_regulations");
        assertThat(plannedLaws).hasSize(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> plannedLaw = (Map<String, Object>) plannedLaws.getFirst();
        assertThat(plannedLaw)
            .containsEntry("expert_type", "securities_compliance")
            .containsEntry("expert_types",
                List.of("securities_compliance", "laws_and_regulations"))
            .containsEntry("average_rank", 1.0)
            .containsEntry("first_place_count", 1)
            .doesNotContainKey("confidence");

        InOrder workflow = inOrder(deepSeek, lakeSearch, documentTextExtractor);
        ArgumentCaptor<String> plannerPrompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> extractorPrompt = ArgumentCaptor.forClass(String.class);
        workflow.verify(deepSeek).plan(plannerPrompt.capture());
        workflow.verify(lakeSearch).findDocument("law-repo", "上市公司信息披露管理办法");
        workflow.verify(lakeSearch).downloadDocument("file-1");
        workflow.verify(documentTextExtractor)
            .extract("上市公司信息披露管理办法.docx", downloaded);
        workflow.verify(deepSeek).extract(extractorPrompt.capture());
        assertThat(plannerPrompt.getValue())
            .contains("上市公司（信息披露义务人）")
            .contains("上市公司发生重大诉讼；事项类型为重大诉讼");
        assertThat(extractorPrompt.getValue())
            .contains("上市公司（信息披露义务人）")
            .contains("上市公司发生重大诉讼；事项类型为重大诉讼");
    }

    @Test
    void skipsTimedOutExtractorBatchAndReturnsWarning() {
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[{
              "expert_type":"laws_and_regulations",
              "name":"测试法规","aliases":[],"issuer":"测试机构",
              "rule_level":"法律","reason":"测试","confidence":0.9
            }],"search_queries":["测试"]}
            """);
        byte[] downloaded = "document".getBytes();
        when(lakeSearch.findDocument("law-repo", "测试法规"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-1", "测试法规.txt", "txt", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument("file-1")).thenReturn(downloaded);
        when(documentTextExtractor.extract("测试法规.txt", downloaded))
            .thenReturn("第一条 测试法规正文。");
        when(deepSeek.extract(any())).thenThrow(new LawHttpClient.DownstreamTimeoutException(
            "下游接口调用超时", new java.net.http.HttpTimeoutException("timeout")));

        Map<String, Object> result = service.search(request());

        assertThat((List<?>) result.get("rule_list")).isEmpty();
        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        assertThat((List<?>) summary.get("warnings"))
            .anyMatch(item -> String.valueOf(item).equals(
                "DeepSeek-Flash 条文分析超时，已终止本批次：测试法规"));
    }

    @Test
    void plannerUsesMajorityVotesAndAverageRankWithoutKeepingSingletons() {
        properties.getConsensus().getPlanner().setEnabled(true);
        properties.getConsensus().getPlanner().setAgreementThreshold(0.8);
        when(deepSeek.plan(any())).thenReturn(
            planJson("甲法规", "乙法规", "丙法规"),
            planJson("乙法规", "甲法规", "丁法规"),
            planJson("甲法规", "乙法规", "戊法规"));

        Map<String, Object> result = service.search(request());

        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> laws =
            (List<Map<String, Object>>) summary.get("candidate_regulations");
        assertThat(laws).extracting(item -> item.get("name"))
            .containsExactly("甲法规", "乙法规");
        assertThat(laws.get(0)).containsEntry("vote_count", 3)
            .containsEntry("average_rank", 4.0 / 3.0)
            .containsEntry("first_place_count", 2)
            .containsEntry("selection_status", "CONSENSUS");
        assertThat(laws.get(1)).containsEntry("vote_count", 3)
            .containsEntry("average_rank", 5.0 / 3.0)
            .containsEntry("first_place_count", 1)
            .containsEntry("selection_status", "CONSENSUS");
        @SuppressWarnings("unchecked")
        Map<String, Object> consensus = (Map<String, Object>) summary.get("consensus");
        assertThat(consensus).containsEntry("planner_attempt_count", 3)
            .containsEntry("planner_third_attempt_triggered", true);
        verify(deepSeek, times(3)).plan(any());
    }

    @Test
    void keepsExplicitCitationWhenEveryPlannerAttemptIsMalformed() {
        properties.getConsensus().getPlanner().setEnabled(true);
        when(deepSeek.plan(any())).thenReturn("not-json");
        when(lakeSearch.findDocument(any(), any()))
            .thenThrow(new IllegalStateException("测试知识库未命中"));
        SearchRequest citedRequest = new SearchRequest(
            "请根据《测试法规》第七十八条判断是否需要审批", "是否需要审批",
            "测试主体", "用户明确引用第七十八条", 8, List.of());

        Map<String, Object> result = service.search(citedRequest);

        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> laws =
            (List<Map<String, Object>>) summary.get("candidate_regulations");
        assertThat(laws).singleElement().satisfies(law -> assertThat(law)
            .containsEntry("name", "测试法规")
            .containsEntry("selection_status", "PINNED_CITATION")
            .containsEntry("pinned", true));
        assertThat((List<?>) summary.get("warnings"))
            .anyMatch(item -> String.valueOf(item).contains("所有候选法规规划调用均失败"));
        verify(deepSeek, times(3)).plan(any());
        verify(lakeSearch).findDocument("law-repo", "测试法规");
    }

    @Test
    void extractorRunsThreeAttemptsConcurrentlyAndKeepsArticleWithMajorityVote() {
        properties.getConsensus().getExtractor().setEnabled(true);
        properties.setFilterUnverifiedRules(true);
        properties.setMinimumRelevanceScore(3);
        extractorAttemptExecutor = Executors.newFixedThreadPool(3);
        LawKnowledgeProperties lawProperties = new LawKnowledgeProperties();
        lawProperties.getLakeSearch().setRagRepositoryId("law-repo");
        LawNameStandardizer lawNameStandardizer = new LawNameStandardizer();
        service = new LegalBasisSearchService(properties, lawProperties, deepSeek, lakeSearch,
            documentTextExtractor, lawNameStandardizer,
            new LegalCitationExtractor(lawNameStandardizer), new LegalBasisPromptTemplates(), http,
            Runnable::run, Runnable::run, Runnable::run, extractorAttemptExecutor);
        when(deepSeek.plan(any())).thenReturn(planJson("测试法规"));
        byte[] downloaded = "document".getBytes();
        when(lakeSearch.findDocument("law-repo", "测试法规"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-1", "测试法规.txt", "txt", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument("file-1")).thenReturn(downloaded);
        when(documentTextExtractor.extract("测试法规.txt", downloaded)).thenReturn("""
            第一条 甲事项应当履行审批程序。
            第二条 乙事项应当履行备案程序。
            """);
        CountDownLatch concurrentCalls = new CountDownLatch(3);
        AtomicInteger callIndex = new AtomicInteger();
        when(deepSeek.extract(any())).thenAnswer(invocation -> {
            int index = callIndex.getAndIncrement();
            concurrentCalls.countDown();
            if (!concurrentCalls.await(3, TimeUnit.SECONDS)) {
                throw new AssertionError("同一法规批次的三次提取没有并发执行");
            }
            return index == 1
                ? ruleJson("第二条", "第二条 乙事项应当履行备案程序。", 4)
                : ruleJson("第一条", "第一条 甲事项应当履行审批程序。", index == 0 ? 5 : 4);
        });

        Map<String, Object> result = service.search(request());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rules = (List<Map<String, Object>>) result.get("rule_list");
        assertThat(rules).hasSize(1);
        assertThat(rules.getFirst())
            .containsEntry("rule_number", "第一条")
            .containsEntry("relevance_score", 5)
            .containsEntry("consensus_vote_count", 2)
            .containsEntry("consensus_attempt_count", 3)
            .containsEntry("consensus_status", "CONSENSUS");
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) result.get("search_summary");
        @SuppressWarnings("unchecked")
        Map<String, Object> consensus =
            (Map<String, Object>) summary.get("consensus");
        assertThat(consensus).containsEntry("extractor_total_attempts", 3)
            .containsEntry("extractor_third_attempt_batches", 0);
        verify(deepSeek, times(3)).extract(any());
    }

    @Test
    void usesConfiguredDocumentPreviewUrl() {
        properties.setDocumentPreviewUrl("https://example.test/custom-preview");
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[{
              "expert_type":"exchange_rules",
              "name":"测试规则","aliases":[],"issuer":"测试机构",
              "rule_level":"自律规则","reason":"测试","confidence":0.8
            }],"search_queries":["测试"]}
            """);
        byte[] downloaded = "text-binary".getBytes();
        when(lakeSearch.findDocument("law-repo", "测试规则"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file/id&1", "测试 规则.txt", "txt", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument("file/id&1")).thenReturn(downloaded);
        when(documentTextExtractor.extract("测试 规则.txt", downloaded))
            .thenReturn("第一条 应当遵守测试规则。");
        when(deepSeek.extract(any())).thenReturn("""
            {"rules":[{
              "rule_number":"第一条",
              "rule_content":"第一条 应当遵守测试规则。",
              "match_description":"直接相关",
              "relevance_score":5
            }]}
            """);

        Map<String, Object> result = service.search(request());

        @SuppressWarnings("unchecked")
        Map<String, Object> rule = (Map<String, Object>) ((List<?>) result.get("rule_list"))
            .getFirst();
        assertThat(rule).containsEntry("rule_url",
            "https://example.test/custom-preview?url=file/id%261&title="
                + "%E6%B5%8B%E8%AF%95%20%E8%A7%84%E5%88%99.txt&type=0");
    }

    @Test
    void rejectsModelRuleThatIsNotPresentInDownloadedSource() {
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[{
              "expert_type":"exchange_rules",
              "name":"测试规则","aliases":[],"issuer":"测试机关",
              "rule_level":"自律规则","reason":"测试","confidence":0.8
            }],"search_queries":["测试"]}
            """);
        byte[] downloaded = "pdf-binary".getBytes();
        when(lakeSearch.findDocument("law-repo", "测试规则"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-2", "测试规则.pdf", "pdf", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument("file-2")).thenReturn(downloaded);
        when(documentTextExtractor.extract("测试规则.pdf", downloaded))
            .thenReturn("测试规则\n第一条 应当及时披露。");
        when(deepSeek.extract(any())).thenReturn("""
            {"rules":[{
              "rule_number":"第二条",
              "rule_content":"第二条 禁止实施模型编造的行为。",
              "match_description":"模型编造内容",
              "relevance_score":5
            }]}
            """);

        Map<String, Object> result = service.search(request());

        assertThat((List<?>) result.get("rule_list")).isEmpty();
        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        assertThat((List<?>) summary.get("warnings"))
            .anyMatch(item -> String.valueOf(item).contains("无法在原文中定位"));
    }

    @Test
    void retainsUnverifiedRuleWhenSourceFilterIsDisabled() {
        properties.setFilterUnverifiedRules(false);
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[{
              "expert_type":"exchange_rules",
              "name":"测试规则","aliases":[],"issuer":"测试机关",
              "rule_level":"自律规则","reason":"测试","confidence":0.8
            }],"search_queries":["测试"]}
            """);
        byte[] downloaded = "pdf-binary".getBytes();
        when(lakeSearch.findDocument("law-repo", "测试规则"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-unverified", "测试规则.pdf", "pdf", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument("file-unverified")).thenReturn(downloaded);
        when(documentTextExtractor.extract("测试规则.pdf", downloaded))
            .thenReturn("测试规则\n第一条 应当及时披露。");
        when(deepSeek.extract(any())).thenReturn("""
            {"rules":[{
              "rule_number":"第二条",
              "rule_content":"第二条 禁止实施模型编造的行为。",
              "match_description":"无法在原文定位",
              "relevance_score":5
            }]}
            """);

        Map<String, Object> result = service.search(request());

        @SuppressWarnings("unchecked")
        Map<String, Object> rule = (Map<String, Object>) ((List<?>) result.get("rule_list"))
            .getFirst();
        assertThat(rule)
            .doesNotContainKeys("source_verified", "source_match_type");
        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        assertThat((List<?>) summary.get("warnings"))
            .noneMatch(item -> String.valueOf(item).contains("原文"));
    }

    @Test
    void verifiesRuleAcrossPdfLineBreaksAndPageNumber() {
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[{
              "expert_type":"securities_compliance",
              "name":"证券公司监督管理条例","aliases":[],"issuer":"国务院",
              "rule_level":"行政法规","reason":"证券自营业务规定","confidence":0.9
            }],"search_queries":["证券公司 自营业务"]}
            """);
        byte[] downloaded = "pdf-binary".getBytes();
        when(lakeSearch.findDocument("law-repo", "证券公司监督管理条例"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-43", "证券公司监督管理条例.pdf", "pdf", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument("file-43")).thenReturn(downloaded);
        when(documentTextExtractor.extract("证券公司监督管理条例.pdf", downloaded))
            .thenReturn("""
                第四十三条 证券公司从事证券自营业务，不得有下列行
                为：
                (一)违反规定购买本证券公司控股股东或者与本证券公司
                有其他重大利害关系的发行人发行的证券；

                - 14 -

                (二)违反规定委托他人代为买卖证券；
                (三)利用内幕信息买卖证券或者操纵证券市场；
                (四)法律、行政法规或者国务院证券监督管理机构禁止的其
                他行为。
                """);
        when(deepSeek.extract(any())).thenReturn("""
            {"rules":[{
              "rule_number":"第四十三条",
              "rule_content":"证券公司从事证券自营业务，不得有下列行为：(一)违反规定购买本证券公司控股股东或者与本证券公司有其他重大利害关系的发行人发行的证券；(二)违反规定委托他人代为买卖证券；(三)利用内幕信息买卖证券或者操纵证券市场；(四)法律、行政法规或者国务院证券监督管理机构禁止的其他行为。",
              "match_description":"证券自营业务禁止性规定",
              "relevance_score":5
            }]}
            """);

        Map<String, Object> result = service.search(request());

        @SuppressWarnings("unchecked")
        Map<String, Object> rule = (Map<String, Object>) ((List<?>) result.get("rule_list"))
            .getFirst();
        assertThat(rule)
            .containsEntry("source_verified", true)
            .containsEntry("source_match_type", "exact");
    }

    @Test
    void retainsOrderedClauseMatchWithReviewWarning() {
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[{
              "expert_type":"exchange_rules",
              "name":"测试规则","aliases":[],"issuer":"测试机关",
              "rule_level":"自律规则","reason":"测试","confidence":0.8
            }],"search_queries":["测试"]}
            """);
        byte[] downloaded = "pdf-binary".getBytes();
        when(lakeSearch.findDocument("law-repo", "测试规则"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-3", "测试规则.pdf", "pdf", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument("file-3")).thenReturn(downloaded);
        when(documentTextExtractor.extract("测试规则.pdf", downloaded))
            .thenReturn("""
                第一条 从事相关业务，应当遵守下列规定：
                测试规则内部资料
                （一）建立健全内部控制制度；
                （二）真实准确完整地履行披露义务。
                """);
        when(deepSeek.extract(any())).thenReturn("""
            {"rules":[{
              "rule_number":"第一条",
              "rule_content":"第一条 从事相关业务，应当遵守下列规定：（一）建立健全内部控制制度；（二）真实准确完整地履行披露义务。",
              "match_description":"相关业务规定",
              "relevance_score":5
            }]}
            """);

        Map<String, Object> result = service.search(request());

        @SuppressWarnings("unchecked")
        Map<String, Object> rule = (Map<String, Object>) ((List<?>) result.get("rule_list"))
            .getFirst();
        assertThat(rule).containsEntry("source_match_type", "ordered_clauses");
        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        assertThat((List<?>) summary.get("warnings"))
            .anyMatch(item -> String.valueOf(item).contains("分段顺序匹配"));
    }

    @Test
    void groupsSameLawAndSortsItsRulesByArticleNumber() {
        properties.setFilterUnverifiedRules(false);
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[
              {"expert_type":"laws_and_regulations","name":"乙法","aliases":[],
               "issuer":"乙机关","rule_level":"法律","reason":"乙法理由","confidence":0.9},
              {"expert_type":"laws_and_regulations","name":"甲法","aliases":[],
               "issuer":"甲机关","rule_level":"法律","reason":"甲法理由","confidence":0.8}
            ],"search_queries":["测试"]}
            """);
        when(lakeSearch.findDocument("law-repo", "乙法"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-b", "乙法.txt", "txt", "SUCCESS", 10, 1));
        when(lakeSearch.findDocument("law-repo", "甲法"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-a", "甲法.txt", "txt", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument(any())).thenReturn("binary".getBytes());
        when(documentTextExtractor.extract(any(), any())).thenReturn("法规全文");
        when(deepSeek.extract(any())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(0);
            if (prompt.contains("乙法")) {
                return """
                    {"rules":[
                      {"rule_number":"第五十六条","rule_content":"乙法第五十六条",
                       "match_description":"相关","relevance_score":4},
                      {"rule_number":"第四条","rule_content":"乙法第四条",
                       "match_description":"直接相关","relevance_score":5}
                    ]}
                    """;
            }
            return """
                {"rules":[
                  {"rule_number":"第六十三条","rule_content":"甲法第六十三条",
                   "match_description":"直接相关","relevance_score":5},
                  {"rule_number":"第二十四条","rule_content":"甲法第二十四条",
                   "match_description":"直接相关","relevance_score":5},
                  {"rule_number":"第四十条","rule_content":"甲法第四十条",
                   "match_description":"相关","relevance_score":4}
                ]}
                """;
        });

        Map<String, Object> result = service.search(request());

        List<?> rules = (List<?>) result.get("rule_list");
        List<String> ruleLabels = rules.stream().map(item -> {
            Map<?, ?> rule = (Map<?, ?>) item;
            return rule.get("rule_name") + "-" + rule.get("rule_number");
        }).toList();
        assertThat(ruleLabels).containsExactly(
            "乙法-第四条",
            "乙法-第五十六条",
            "甲法-第二十四条",
            "甲法-第四十条",
            "甲法-第六十三条");
        List<String> ruleIds = rules.stream()
            .map(item -> String.valueOf(((Map<?, ?>) item).get("rule_id")))
            .toList();
        assertThat(ruleIds)
            .containsExactly("R-001", "R-002", "R-003", "R-004", "R-005");
    }

    @Test
    void prioritizesShenzhenStockExchangeCandidatesAndRules() {
        properties.setFilterUnverifiedRules(false);
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[
              {"rank":2,"expert_type":"exchange_rules","name":"上交所规则","aliases":[],
               "issuer":"上海证券交易所","rule_level":"交易所业务规则",
               "reason":"上交所规则理由","confidence":0.95},
              {"rank":1,"expert_type":"exchange_rules","name":"深交所规则","aliases":[],
               "issuer":"深圳证券交易所","rule_level":"交易所业务规则",
               "reason":"深交所规则理由","confidence":0.80}
            ],"search_queries":["测试"]}
            """);
        when(lakeSearch.findDocument("law-repo", "深交所规则"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-szse", "深交所规则.txt", "txt", "SUCCESS", 10, 1));
        when(lakeSearch.findDocument("law-repo", "上交所规则"))
            .thenReturn(new LakeSearchGateway.LakeSearchFile(
                "file-sse", "上交所规则.txt", "txt", "SUCCESS", 10, 1));
        when(lakeSearch.downloadDocument(any())).thenReturn("binary".getBytes());
        when(documentTextExtractor.extract(any(), any())).thenReturn("法规全文");
        when(deepSeek.extract(any())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(0);
            if (prompt.contains("深交所规则")) {
                return """
                    {"rules":[{"rule_number":"第二条","rule_content":"深交所规则第二条",
                    "match_description":"相关","relevance_score":4}]}
                    """;
            }
            return """
                {"rules":[{"rule_number":"第一条","rule_content":"上交所规则第一条",
                "match_description":"直接相关","relevance_score":5}]}
                """;
        });

        Map<String, Object> result = service.search(request());

        Map<?, ?> summary = (Map<?, ?>) result.get("search_summary");
        List<?> plannedLaws = (List<?>) summary.get("candidate_regulations");
        assertThat(plannedLaws.stream()
            .map(item -> String.valueOf(((Map<?, ?>) item).get("issuer"))))
            .containsExactly("深圳证券交易所", "上海证券交易所");

        List<?> rules = (List<?>) result.get("rule_list");
        assertThat(rules.stream()
            .map(item -> String.valueOf(((Map<?, ?>) item).get("issuer"))))
            .containsExactly("深圳证券交易所", "上海证券交易所");
    }

    @Test
    void downloadsDocumentsAndExtractsRulesInParallel() throws Exception {
        when(deepSeek.plan(any())).thenReturn("""
            {"candidate_regulations":[
              {"expert_type":"exchange_rules","name":"测试规则甲","aliases":[],
               "issuer":"测试机关","rule_level":"自律规则","reason":"测试甲","confidence":0.9},
              {"expert_type":"laws_and_regulations","name":"测试规则乙","aliases":[],
               "issuer":"测试机关","rule_level":"法律","reason":"测试乙","confidence":0.8}
            ],"search_queries":["测试"]}
            """);

        CountDownLatch documentCalls = new CountDownLatch(2);
        when(lakeSearch.findDocument(any(), any())).thenAnswer(invocation -> {
            String name = invocation.getArgument(1);
            documentCalls.countDown();
            if (!documentCalls.await(3, TimeUnit.SECONDS)) {
                throw new AssertionError("法规全文查询未并行执行");
            }
            return new LakeSearchGateway.LakeSearchFile(
                "file-" + name, name + ".txt", "txt", "SUCCESS", 10, 1);
        });
        when(lakeSearch.downloadDocument(any())).thenReturn("binary".getBytes());
        when(documentTextExtractor.extract(any(), any())).thenAnswer(invocation -> {
            String fileName = invocation.getArgument(0);
            return fileName.contains("甲") ? "第一条 甲规则。" : "第一条 乙规则。";
        });

        CountDownLatch extractorCalls = new CountDownLatch(2);
        when(deepSeek.extract(any())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(0);
            extractorCalls.countDown();
            if (!extractorCalls.await(3, TimeUnit.SECONDS)) {
                throw new AssertionError("法条模型过滤未并行执行");
            }
            String content = prompt.contains("甲规则") ? "第一条 甲规则。" : "第一条 乙规则。";
            return """
                {"rules":[{"rule_number":"第一条","rule_content":"%s",
                "match_description":"直接相关","relevance_score":5}]}
                """.formatted(content);
        });

        documentExecutor = Executors.newFixedThreadPool(2);
        extractorExecutor = Executors.newFixedThreadPool(2);
        LegalBasisSearchProperties properties = new LegalBasisSearchProperties();
        properties.setCandidateDocumentTopN(2);
        properties.getConsensus().getPlanner().setEnabled(false);
        properties.getConsensus().getExtractor().setEnabled(false);
        LawKnowledgeProperties lawProperties = new LawKnowledgeProperties();
        lawProperties.getLakeSearch().setRagRepositoryId("law-repo");
        LawNameStandardizer lawNameStandardizer = new LawNameStandardizer();
        service = new LegalBasisSearchService(properties, lawProperties, deepSeek, lakeSearch,
            documentTextExtractor, lawNameStandardizer,
            new LegalCitationExtractor(lawNameStandardizer), new LegalBasisPromptTemplates(), http,
            documentExecutor, documentExecutor, extractorExecutor, Runnable::run);

        Map<String, Object> result = service.search(request());

        assertThat(documentCalls.getCount()).isZero();
        assertThat(extractorCalls.getCount()).isZero();
        assertThat((List<?>) result.get("rule_list")).hasSize(2);
    }

    private String planJson(String... lawNames) {
        StringBuilder candidates = new StringBuilder();
        for (int index = 0; index < lawNames.length; index++) {
            if (index > 0) {
                candidates.append(',');
            }
            candidates.append("""
                {"rank":%d,"expert_types":["laws_and_regulations"],
                 "name":"%s","aliases":[],"issuer":"测试机构",
                 "rule_level":"法律","reason":"测试",
                 "candidate_relation":["DIRECT_RULE"]}
                """.formatted(index + 1, lawNames[index]));
        }
        return """
            {"candidate_regulations":[%s],"search_queries":["测试"]}
            """.formatted(candidates);
    }

    private String ruleJson(String number, String content, int score) {
        return """
            {"rules":[{"rule_number":"%s","rule_content":"%s",
              "article_relation":"DIRECT_RULE","conclusion_effect":"SUPPORTS",
              "match_description":"直接相关","relevance_score":%d}]}
            """.formatted(number, content, score);
    }

    private SearchRequest request() {
        return new SearchRequest("上市公司发生重大诉讼时如何披露？",
            "重大诉讼的信息披露义务",
            "上市公司（信息披露义务人）",
            "上市公司发生重大诉讼；事项类型为重大诉讼",
            8, List.of("中国证券监督管理委员会"));
    }
}
