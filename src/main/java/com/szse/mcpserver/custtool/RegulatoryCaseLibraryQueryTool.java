package com.szse.mcpserver.custtool;

import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.model.LawModels.QueryRequest;
import com.szse.mcpserver.law.model.LawModels.QueryResult;
import com.szse.mcpserver.law.service.RegulatoryKnowledgeService;
import com.szse.mcpserver.tool.McpTool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class RegulatoryCaseLibraryQueryTool implements McpTool {
    private final List<String> DEFAULT_TAGS = List.of("中国证券监督管理委员会", "上海证券交易所",
        "北京证券交易所", "中国证券业协会", "中国证券投资基金业协会",
        "中国证券登记结算有限责任公司", "中国银行间市场交易商协会", "中国金融期货交易所",
        "上海期货交易所", "大连商品交易所", "郑州商品交星所");
    private final RegulatoryKnowledgeService knowledgeService;
    private final LawHttpClient http;

    @Override
    public String name() {
        return "query_regulatory_case_library";
    }

    @Override
    public String description() {
        return "根据关键字检索法规法条：支持法规问答、法律法规FAQ";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("query", Map.of("type", "string", "description", "用户问题，必填"));
        properties.put("tags",
            Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "法规来源机构: 中国证券监督管理委员会, 上海证券交易所, 北京证券交易所, 中国证券业协会, 中国证券投资基金业协会,中国证券登记结算有限责任公司, 中国银行间市场交易商协会, 中国金融期货交易所,上海期货交易所,大连商品交易所, 郑州商品交易所"));
        return Map.of("type", "object", "properties", properties, "required", List.of("query"));
    }

    @Override
    public Object execute(Map<String, Object> args) {
        log.info("法规库：大模型请求参数：{}", args);
        if (args == null) {
            throw new IllegalArgumentException("参数不能为空");
        }
        String query = string(args.get("query"));
        if (query.isBlank()) {
            throw new IllegalArgumentException("query 不能为空");
        }
        QueryRequest request = new QueryRequest(query,
            stringList(args.getOrDefault("tags", DEFAULT_TAGS)));
        log.info("调用法规知识库 MCP，query={}, tags={}", request.query(), request.tags());
        QueryResult result = knowledgeService.query(request);

        List<Map<String, Object>> answer =
            http.readJson(
                result.answer(),
                new TypeReference<List<Map<String, Object>>>() {
                }
            );
        return http.writeJson(
            Map.of("errorFlag", result.errorFlag(), "answer", answer, "mode",
                result.mode(), "subQueries", result.subQueries()));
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
}
