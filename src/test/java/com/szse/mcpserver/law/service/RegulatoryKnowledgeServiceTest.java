package com.szse.mcpserver.law.service;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import com.szse.mcpserver.law.gateway.LakeSearchGateway;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LawModels.QueryRequest;
import com.szse.mcpserver.law.model.LawModels.QueryResult;
import com.szse.mcpserver.law.model.LawModels.TaggedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegulatoryKnowledgeServiceTest {
    @Mock
    OrganizationExtractor organizationExtractor;
    @Mock
    LakeSearchGateway lakeSearch;
    @Mock
    LawHttpClient http;

    private LawKnowledgeProperties properties;
    private RegulatoryKnowledgeService service;

    @BeforeEach
    void setUp() {
        properties = new LawKnowledgeProperties();
        properties.setRetryCount(1);
        properties.getLakeSearch().setRagRepositoryId("rag-repo");
        service = new RegulatoryKnowledgeService(properties, organizationExtractor,
            lakeSearch, http, Runnable::run);
    }

    @Test
    void journalQueryUsesJournalCredentialsAndRepository() {
        properties.getJournalKnowledge().setUsername("journal-user");
        properties.getJournalKnowledge().setPassword("journal-password");
        properties.getJournalKnowledge().setRepositoryId("journal-repo");
        Map<String, String> headers = Map.of("Authorization", "journal-auth");
        when(http.lakeHeaders("journal-user", "journal-password")).thenReturn(headers);
        when(http.writeJson(any())).thenReturn("[]");
        when(organizationExtractor.tagAll("审计质量", List.of("审计质量"))).thenReturn(
            List.of(new TaggedQuery("审计质量", List.of())));
        when(lakeSearch.search(any(), anyList(), eq("journal-repo"), anyInt(), eq(true),
            eq(headers))).thenReturn(List.of());

        QueryResult result = service.queryJournal(request("审计质量", List.of()));

        assertThat(result.errorFlag()).isEqualTo(6);
        verify(lakeSearch).search(any(), anyList(), eq("journal-repo"), anyInt(), eq(true),
            eq(headers));
        verify(lakeSearch, never()).search(any(), anyList(), eq("rag-repo"), anyInt(),
            anyBoolean(), anyMap());
    }


    @Test
    void skipsCorrelatedContextQueryWhenDisabled() {
        properties.getLakeSearch().setCorrelatedContextEnabled(false);
        when(organizationExtractor.tagAll("query", List.of("query"))).thenReturn(
            List.of(new TaggedQuery("query", List.of())));
        when(lakeSearch.search(any(), anyList(), eq("rag-repo"), anyInt(), eq(true))).thenReturn(
            List.of(chunk("rule.pdf", "article 1", "content", 0.9)));

        QueryResult result = service.query(request("query", List.of()));

        assertThat(result.errorFlag()).isZero();
        verify(lakeSearch, never()).getCorrelatedContext(anyList(), anyString(), anyInt());
    }

    private QueryRequest request(String query, List<String> tags) {
        return new QueryRequest(query, tags);
    }

    private Map<String, Object> chunk(String title, String subtitle, String content, double score) {
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("title", title);
        chunk.put("subtitle", title + "\n" + subtitle);
        chunk.put("content", content);
        chunk.put("score", score);
        chunk.put("tags", List.of("深圳证券交易所"));
        chunk.put("file_id", "file-1");
        chunk.put("chunk_id", "chunk-1");
        chunk.put("component_num", 0);
        return chunk;
    }
}
