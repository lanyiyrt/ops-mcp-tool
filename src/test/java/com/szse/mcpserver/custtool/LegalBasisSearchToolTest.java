package com.szse.mcpserver.custtool;

import com.szse.mcpserver.config.LegalBasisSearchProperties;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LegalBasisModels.SearchRequest;
import com.szse.mcpserver.law.service.LegalBasisSearchService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegalBasisSearchToolTest {
    @Test
    void exposesIndependentToolAndPassesStructuredQuestion() {
        LegalBasisSearchService service = mock(LegalBasisSearchService.class);
        LawHttpClient http = mock(LawHttpClient.class);
        when(service.search(any(SearchRequest.class))).thenReturn(
            Map.of("schema_version", "1.0", "rule_list", List.of()));
        when(http.writeJson(any())).thenReturn("{\"schema_version\":\"1.0\",\"rule_list\":[]}");
        LegalBasisSearchTool tool = new LegalBasisSearchTool(
            service, http, new LegalBasisSearchProperties());

        Object result = tool.execute(Map.of(
            "query", "测试问题",
            "coreQuestion", "测试核心问题",
            "entities", "国有主体A（转让方）、上市公司（标的）",
            "key_facts", "A通过持股平台间接控制上市公司；转让方式未明确",
            "tags", List.of("深圳证券交易所"),
            "topN", 5));

        assertThat(tool.name()).isEqualTo("search_legal_basis");
        assertThat(result).isEqualTo("{\"schema_version\":\"1.0\",\"rule_list\":[]}");
        @SuppressWarnings("unchecked")
        Map<String, Object> properties =
            (Map<String, Object>) tool.inputSchema().get("properties");
        assertThat(properties.keySet())
            .containsExactly("query", "coreQuestion", "entities", "key_facts", "topN", "tags");
        @SuppressWarnings("unchecked")
        List<String> required = (List<String>) tool.inputSchema().get("required");
        assertThat(required).containsExactly("query");
        verify(service).search(new SearchRequest(
            "测试问题", "测试核心问题",
            "国有主体A（转让方）、上市公司（标的）",
            "A通过持股平台间接控制上市公司；转让方式未明确",
            5, List.of("深圳证券交易所")));
    }

    @Test
    void configuredTopNOverridesInterfaceTopN() {
        LegalBasisSearchService service = mock(LegalBasisSearchService.class);
        LawHttpClient http = mock(LawHttpClient.class);
        LegalBasisSearchProperties properties = new LegalBasisSearchProperties();
        properties.setTopN(3);
        when(service.search(any(SearchRequest.class))).thenReturn(Map.of());
        when(http.writeJson(any())).thenReturn("{}");
        LegalBasisSearchTool tool = new LegalBasisSearchTool(service, http, properties);

        tool.execute(Map.of("query", "test", "topN", 10));

        verify(service).search(new SearchRequest(
            "test", "", "", "", 3, List.of()));
    }
}
