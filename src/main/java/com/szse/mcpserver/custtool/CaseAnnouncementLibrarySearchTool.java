package com.szse.mcpserver.custtool;

import com.szse.mcpserver.config.CninfoProperties;
import com.szse.mcpserver.service.CninfoAnnouncementClient;
import com.szse.mcpserver.tool.McpTool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
@Slf4j
public class CaseAnnouncementLibrarySearchTool implements McpTool {
    private static final Set<String> RETRIEVE_METHODS = Set.of("embedding", "keyword", "hybrid",
        "hybrid-rerank");

    private final CninfoAnnouncementClient announcementClient;
    private final CninfoProperties properties;

    @Override
    public String name() {
        return "search_case_announcement_library";
    }

    @Override
    public String description() {
        return "公告案例库，其中包含监管函件等公告内容";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("question", Map.of("type", "string", "description", "用户检索问题，必填"));
        properties.put("startTime", Map.of("type", "string", "description",
            "公告披露日期开始时间，默认时间设置为，格式 YYYY-MM-DD"));
        properties.put("endTime",
            Map.of("type", "string", "description", "公告披露日期结束时间，格式 YYYY-MM-DD"));
        // 这些参数暂时不对外，接口使用默认值
        // properties.put("secCode", Map.of("type", "string", "description", "证券代码，不带市场后缀，例如 300750"));
        // properties.put("secName", Map.of("type", "string", "description", "证券简称"));
        // properties.put("topK", Map.of("type", "integer", "description",
        //     "召回段落条数，默认值由 cninfo.default-top-k 配置，最大 100"));
        //    properties.put(
        //        "retrieveMethod",
        //        Map.of(
        //            "type", "string",
        //            "description", "检索方法，默认 hybrid-rerank",
        //            "enum", List.of("embedding", "keyword", "hybrid", "hybrid-rerank")));
        // properties.put("minScore", Map.of("type", "number", "description", "搜索精确度，0-1，默认 0.4"));
        // properties.put("embeddingWeight", Map.of("type", "number", "description", "混合检索语义权重，0-1"));
        // properties.put("keywordWeight", Map.of("type", "number", "description", "混合检索关键词权重，0-1"));
        // properties.put("timeWeight", Map.of("type", "number", "description", "混合检索时间权重，0-1"));
        // properties.put("secCategory", Map.of("type", "string", "description", "证券类别，按下游接口枚举填写"));
        // properties.put("socket", Map.of("type", "string", "description", "证券板块，按下游接口字段名 socket 传递"));
        // properties.put(
        //    "announcementMinCode", Map.of("type", "string", "description", "公告小类代码，多个值用 | 分隔"));
        //    properties.put("taskId", Map.of("type", "string", "description", "任务 Id，可选"));

        return Map.of("type", "object", "properties", properties, "required", List.of("question"));
    }

    @Override
    public Object execute(Map<String, Object> args) {
        log.info("公告库：大模型请求参数：{}", args);
        Map<String, Object> sanitizedArgs = validateAndNormalize(args);
        return announcementClient.searchRegulatoryLetters(sanitizedArgs);
    }

    private Map<String, Object> validateAndNormalize(Map<String, Object> args) {
        if (args == null) {
            throw new IllegalArgumentException("参数不能为空");
        }

        Map<String, Object> sanitized = new LinkedHashMap<>(args);
        String question = stringValue(sanitized.get("question"));
        if (question.isBlank()) {
            throw new IllegalArgumentException("question 不能为空");
        }
        sanitized.put("question", question);

        normalizeTopK(sanitized);
        validateRetrieveMethod(sanitized);
        validateDate(sanitized, "startTime");
        validateDate(sanitized, "endTime");
        validateWeight(sanitized, "minScore");
        validateWeight(sanitized, "embeddingWeight");
        validateWeight(sanitized, "keywordWeight");
        validateWeight(sanitized, "timeWeight");
        return sanitized;
    }

    private void normalizeTopK(Map<String, Object> args) {
        Object value = args.get("topK");
        if (value == null || stringValue(value).isBlank()) {
            args.put("topK", properties.getDefaultTopK());
            return;
        }
        int topK;
        if (value instanceof Number number) {
            topK = number.intValue();
        } else {
            try {
                topK = Integer.parseInt(stringValue(value));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("topK 必须是整数");
            }
        }
        if (topK < 1 || topK > 100) {
            throw new IllegalArgumentException("topK 必须在 1-100 之间");
        }
        args.put("topK", topK);
    }

    private void validateRetrieveMethod(Map<String, Object> args) {
        Object value = args.get("retrieveMethod");
        if (value == null || stringValue(value).isBlank()) {
            return;
        }
        String method = stringValue(value);
        if (!RETRIEVE_METHODS.contains(method)) {
            throw new IllegalArgumentException(
                "retrieveMethod 只支持 embedding、keyword、hybrid、hybrid-rerank");
        }
        args.put("retrieveMethod", method);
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

    private void validateWeight(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null || stringValue(value).isBlank()) {
            return;
        }
        double weight;
        if (value instanceof Number number) {
            weight = number.doubleValue();
        } else {
            try {
                weight = Double.parseDouble(stringValue(value));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(key + " 必须是数字");
            }
        }
        if (weight < 0 || weight > 1) {
            throw new IllegalArgumentException(key + " 必须在 0-1 之间");
        }
        args.put(key, weight);
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
