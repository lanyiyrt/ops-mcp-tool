package com.szse.mcpserver.custtool;

import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LawModels.QueryRequest;
import com.szse.mcpserver.law.model.LawModels.QueryResult;
import com.szse.mcpserver.law.service.RegulatoryKnowledgeService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JournalKnowledgeLibraryQueryToolTest {
    @Test
    void keepsRegulatoryToolResponseShape() {
        RegulatoryKnowledgeService service = mock(RegulatoryKnowledgeService.class);
        LawHttpClient http = mock(LawHttpClient.class);
        JournalKnowledgeLibraryQueryTool tool =
            new JournalKnowledgeLibraryQueryTool(service, http);
        when(service.queryJournal(any())).thenReturn(
            new QueryResult(0, "[{\"title\":\"期刊\"}]", "question_answer",
                List.of("信息披露")));
        when(http.writeJson(any())).thenReturn(
            "{\"errorFlag\":0,\"answer\":\"[]\",\"mode\":\"question_answer\","
                + "\"subQueries\":[\"信息披露\"]}");

        Object response = tool.execute(Map.of("query", " 信息披露 "));

        assertThat(tool.name()).isEqualTo("query_journal_knowledge_library");
        assertThat(response).isEqualTo(
            "{\"errorFlag\":0,\"answer\":\"[]\",\"mode\":\"question_answer\","
                + "\"subQueries\":[\"信息披露\"]}");
        verify(service).queryJournal(
            new QueryRequest("信息披露", JournalKnowledgeLibraryQueryTool.DEFAULT_TAGS));
    }
}
