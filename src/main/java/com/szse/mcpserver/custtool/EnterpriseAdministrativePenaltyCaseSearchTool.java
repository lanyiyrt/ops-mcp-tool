package com.szse.mcpserver.custtool;

import com.szse.mcpserver.service.EnterpriseProfileCaseClient;
import com.szse.mcpserver.tool.McpTool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@ConditionalOnProperty(prefix = "mcp.tools", name = "preview-enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class EnterpriseAdministrativePenaltyCaseSearchTool implements McpTool {
    private static final Set<String> CASE_SEARCH_SCOPES =
        Set.of("CONTENT", "TITLE", "TITLE_AND_CONTENT", "VIOLATION_DESC", "ARGUE_DESC",
            "RECONSIDER_DESC");
    private static final Set<String> SORT_FIELDS =
        Set.of("RECOMMENDATION", "PENALTY_TIME", "PENALTY_TYPE", "PUNISH_OBJECT_NAME");

    private final EnterpriseProfileCaseClient caseClient;

    @Override
    public String name() {
        return "search_enterprise_administrative_penalty_cases";
    }

    @Override
    public String description() {
        return "检索企业画像中的行政处罚历史案例";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("keyword",
            Map.of("type", "string", "description", "检索关键词，必填，多个检索词用空格连接"));
        properties.put("excludeKeyword", Map.of("type", "string", "description", "不包含关键词"));
        properties.put("penaltyBeginTime",
            Map.of("type", "integer", "description", "处罚开始时间，毫秒时间戳"));
        properties.put("penaltyEndTime",
            Map.of("type", "integer", "description", "处罚结束时间，毫秒时间戳"));
        properties.put("current", Map.of("type", "integer", "description", "当前页码，默认 1"));
        properties.put("size",
            Map.of("type", "integer", "description", "每页数量，默认 100，最大 100"));
        //    properties.put(
        //        "caseSearchScope",
        //        Map.of(
        //            "type", "string",
        //            "description", "检索范围，默认 TITLE_AND_CONTENT",
        //            "enum", List.of("CONTENT", "TITLE", "TITLE_AND_CONTENT", "VIOLATION_DESC",
        // "ARGUE_DESC", "RECONSIDER_DESC")));
        //    properties.put("exactMatch", Map.of("type", "boolean", "description", "是否精确匹配，默认 false"));
        //    properties.put("companyCodes", arraySchema("上市公司代码数组"));
        //    properties.put("punishOrgCode", arraySchema("处罚机构，1：中国证监会，2：中国证监会所属机构"));
        //    properties.put("sectorCodes", arraySchema("所属板块代码"));
        //    properties.put("adoptSrarus", arraySchema("申辩情况，沿用下游字段名 adoptSrarus"));
        //    properties.put("reconsiderStatus", arraySchema("复议情况"));
        //    properties.put("litigateStatus", arraySchema("行政诉讼情况"));
        //    properties.put("writCode", Map.of("type", "string", "description", "文书号"));
        //    properties.put("punishObjectTypeCodes", arraySchema("处罚对象类型代码"));
        //    properties.put("belongBusinessCodes", arraySchema("业务代码"));
        //    properties.put("violationTypeCodes", arraySchema("违规类型"));
        //    properties.put("punishTypeCodes", arraySchema("处罚类型"));
        //    properties.put(
        //        "sortField",
        //        Map.of(
        //            "type", "string",
        //            "description", "排序字段",
        //            "enum", List.of("RECOMMENDATION", "PENALTY_TIME", "PENALTY_TYPE",
        // "PUNISH_OBJECT_NAME")));
        //    properties.put("sortDesc", Map.of("type", "boolean", "description", "排序方向，按下游接口定义传递"));
        //    properties.put("InsiderTrading", Map.of("type", "object", "description", "内幕交易高级筛选条件"));
        //    properties.put("marketManipulation", Map.of("type", "object", "description",
        // "操纵市场高级筛选条件"));

        return Map.of("type", "object", "properties", properties, "required", List.of("keyword"));
    }

    @Override
    public Object execute(Map<String, Object> args) {
        log.info("企业画像-行政处罚历史案例，大模型请求参数：{}", args);
        return caseClient.searchAdministrativePenaltyCases(validateAndNormalize(args));
    }

    private Map<String, Object> validateAndNormalize(Map<String, Object> args) {
        Map<String, Object> sanitized =
            args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args);
        // 设置为100
        sanitized.put("size", sanitized.getOrDefault("size", 100));
        validateEnum(sanitized, "caseSearchScope", CASE_SEARCH_SCOPES);
        validateEnum(sanitized, "sortField", SORT_FIELDS);
        normalizePositiveInt(sanitized, "current", 1, 1, Integer.MAX_VALUE);
        normalizePositiveInt(sanitized, "size", 10, 1, 100);
        normalizeLong(sanitized, "penaltyBeginTime");
        normalizeLong(sanitized, "penaltyEndTime");

        // 默认不返回关键词高亮
        sanitized.put("highlight", false);
        return sanitized;
    }

    private void validateEnum(Map<String, Object> args, String key, Set<String> allowedValues) {
        Object value = args.get(key);
        if (value == null || stringValue(value).isBlank()) {
            return;
        }
        String text = stringValue(value);
        if (!allowedValues.contains(text)) {
            throw new IllegalArgumentException(key + " 不支持：" + text);
        }
        args.put(key, text);
    }

    private void normalizePositiveInt(
        Map<String, Object> args, String key, int defaultValue, int min, int max) {
        Object value = args.get(key);
        if (value == null || stringValue(value).isBlank()) {
            args.put(key, defaultValue);
            return;
        }
        int number;
        if (value instanceof Number n) {
            number = n.intValue();
        } else {
            try {
                number = Integer.parseInt(stringValue(value));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(key + " 必须是整数");
            }
        }
        if (number < min || number > max) {
            throw new IllegalArgumentException(key + " 必须在 " + min + "-" + max + " 之间");
        }
        args.put(key, number);
    }

    private void normalizeLong(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null || stringValue(value).isBlank()) {
            return;
        }
        if (value instanceof Number n) {
            args.put(key, n.longValue());
            return;
        }
        try {
            args.put(key, Long.parseLong(stringValue(value)));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " 必须是毫秒时间戳");
        }
    }

    private Map<String, Object> arraySchema(String description) {
        return Map.of("type", "array", "description", description);
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
