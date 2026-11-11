package com.szse.mcpserver.custtool;

import com.szse.mcpserver.service.EnterpriseProfileCaseClient;
import com.szse.mcpserver.tool.McpTool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@ConditionalOnProperty(prefix = "mcp.tools", name = "preview-enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class EnterpriseDisciplinaryActionCaseSearchTool implements McpTool {
    private static final Set<String> CASE_SEARCH_SCOPES =
        Set.of("CONTENT", "CASETITLE", "VIOLATIONDESC", "DELIBERATIONDESC");

    private final EnterpriseProfileCaseClient caseClient;

    @Override
    public String name() {
        return "search_enterprise_disciplinary_action_cases";
    }

    @Override
    public String description() {
        return "检索企业画像中的纪律处分历史案例";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("keyword",
            Map.of("type", "string", "description", "检索关键字，必填，多个检索词用空格连接"));
        properties.put("excludeKeyword", Map.of("type", "string", "description", "排除关键字"));
        properties.put(
            "punishBeginTime",
            Map.of("type", "string", "description", "处分时间开始，格式 YYYY-MM-DD"));
        properties.put("punishEndTime",
            Map.of("type", "string", "description", "处分时间结束，格式 YYYY-MM-DD"));
        properties.put(
            "happenBeginDate",
            Map.of("type", "string", "description", "违规行为发生查询开始时间，格式 YYYY-MM-DD"));
        properties.put("happenEndDate",
            Map.of("type", "string", "description", "违规行为发生查询结束时间，格式 YYYY-MM-DD"));
        properties.put("current", Map.of("type", "integer", "description", "当前页码，默认 1"));
        properties.put("size",
            Map.of("type", "integer", "description", "每页数量，默认 100，最大 100"));
        //    properties.put(
        //        "caseSearchScope",
        //        Map.of(
        //            "type", "string",
        //            "description", "搜索范围",
        //            "enum", List.of("CONTENT", "CASETITLE", "VIOLATIONDESC", "DELIBERATIONDESC")));
        // properties.put("exactMatch", Map.of("type", "boolean", "description", "是否精确匹配"));
        // properties.put("companyCodes", arraySchema("上市公司代码数组"));
        //    properties.put("punishObjectName", Map.of("type", "string", "description", "处分对象名称"));
        //    properties.put("professorLabelIds", arraySchema("专家标签"));
        //    properties.put("punishObjectIds", arraySchema("处分对象"));
        //    properties.put("punishObjectTypes", arraySchema("处分对象类型"));
        // properties.put("sectorCodes", arraySchema("所属板块"));
        //    properties.put("reliefStatus", arraySchema("减免责情况，1：免于责任，2：减轻责任，3：未减免责任"));
        //    properties.put("checkStatuses", arraySchema("复核情况"));
        //    properties.put("belongBusiness", arraySchema("所属业务"));
        //    properties.put("hearingStatus", arraySchema("听证情况，1：申请听证，2：未申请听证，3：不适用"));
        //    properties.put("writCode", Map.of("type", "string", "description", "文书号"));
        //    properties.put("caseHistoryIds", Map.of("type", "string", "description", "历史案例 ID
        // 集合，类案推荐查询使用"));
        //    properties.put("excludeCaseHistoryIds", arraySchema("排除历史案例 ID 集合"));
        //    properties.put("caseSortField", Map.of("type", "string", "description", "案例排序字段"));
        //    properties.put("sortDesc", Map.of("type", "boolean", "description", "是否倒序排序"));
        //    properties.put("lawIds", arraySchema("法律 ID"));
        //    properties.put("lawItemIds", arraySchema("法律条目 ID"));
        //    properties.put("violationTypeCodes", arraySchema("违规类型"));
        //    properties.put("punishTypes", arraySchema("处分类型"));
        //    properties.put("queryScope", Map.of("type", "string", "description",
        // "查询范围，1：仅我监管，2：仅我组内，3：仅我部门"));
        //    properties.put("regulatorCodes", arraySchema("上市公司所属证监局编码"));

        return Map.of("type", "object", "properties", properties, "required", List.of("keyword"));
    }

    @Override
    public Object execute(Map<String, Object> args) {
        log.info("企业画像-纪律处分历史案例，大模型请求参数：{}", args);
        return caseClient.searchDisciplinaryActionCases(validateAndNormalize(args));
    }

    private Map<String, Object> validateAndNormalize(Map<String, Object> args) {
        Map<String, Object> sanitized =
            args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args);
        sanitized.put("size", sanitized.getOrDefault("size", 100));
        validateEnum(sanitized, "caseSearchScope", CASE_SEARCH_SCOPES);
        normalizePositiveInt(sanitized, "current", 1, 1, Integer.MAX_VALUE);
        normalizePositiveInt(sanitized, "size", 10, 1, 100);
        validateDate(sanitized, "punishBeginTime");
        validateDate(sanitized, "punishEndTime");
        validateDate(sanitized, "happenBeginDate");
        validateDate(sanitized, "happenEndDate");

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

    private void validateDate(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null || stringValue(value).isBlank()) {
            return;
        }
        String text = stringValue(value);
        try {
            LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(key + " 必须是 YYYY-MM-DD 格式");
        }
        args.put(key, text);
    }

    private Map<String, Object> arraySchema(String description) {
        return Map.of("type", "array", "description", description);
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
