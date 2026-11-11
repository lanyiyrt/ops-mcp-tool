package com.szse.mcpserver.custtool;

import com.szse.mcpserver.config.LegalBasisSearchProperties;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LegalBasisModels.SearchRequest;
import com.szse.mcpserver.law.service.LegalBasisSearchService;
import com.szse.mcpserver.tool.McpTool;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(prefix = "mcp.tools", name = "preview-enabled", havingValue = "true")
@RequiredArgsConstructor
public class LegalBasisSearchTool implements McpTool {
    private final LegalBasisSearchService service;
    private final LawHttpClient http;
    private final LegalBasisSearchProperties properties;

    @Override
    public String name() {
        return "search_legal_basis";
    }

    @Override
    public String description() {
        return "根据证券法规问题规划候选法规，从LakeSearch取得原文，并用条文级分析和原文校验返回可追溯法律依据";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("query", Map.of("type", "string", "description", "用户原始问题"));
        properties.put("coreQuestion",
            Map.of("type", "string", "description", "审题后形成的核心法律问题"));
        properties.put("entities", Map.of("type", "string",
            "description", "问题涉及的主体、对象及其角色或关系"));
        properties.put("key_facts", Map.of("type", "string",
            "description", "影响法律适用判断的关键事实"));
        properties.put("topN", Map.of("type", "integer", "minimum", 1, "maximum", 20,
            "default", 8, "description", "最终返回法条数量上限"));
        properties.put("tags", Map.of("type", "array",
            "items", Map.of("type", "string"), "description", "法规发布机构过滤标签"));
        return Map.of("type", "object", "properties", properties,
            "required", List.of("query"), "additionalProperties", false);
    }

    @Override
    public Object execute(Map<String, Object> args) {
        if (args == null) {
            throw new IllegalArgumentException("参数不能为空");
        }
        SearchRequest request = new SearchRequest(
            string(args.get("query")),
            string(args.get("coreQuestion")),
            string(args.get("entities")),
            string(args.get("key_facts")),
            configuredTopN(args),
            stringList(args.get("tags")));
        return http.writeJson(service.search(request));
    }

    private int configuredTopN(Map<String, Object> args) {
        Integer topN = properties.getTopN();
        return topN == null ? intValue(args.get("topN"), 8) : topN;
    }

    private List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(this::string).filter(item -> !item.isBlank()).toList();
    }

    private String string(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(string(value));
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
