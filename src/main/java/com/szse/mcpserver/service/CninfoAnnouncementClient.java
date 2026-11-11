package com.szse.mcpserver.service;

import com.szse.mcpserver.config.CninfoProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Slf4j
public class CninfoAnnouncementClient {
    /**
     * 监管函件
     */
    private static final int REGULATORY_LETTER_SOURCE_TYPE = 16;
    private static final int ANNOUNCEMENT_DOCUMENT_TYPE = 1;

    private final CninfoProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private volatile String accessToken;
    private volatile Instant tokenExpiresAt = Instant.EPOCH;

    public String searchRegulatoryLetters(Map<String, Object> args) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("question", stringValue(args.get("question")));
        parameters.put("sourceType", REGULATORY_LETTER_SOURCE_TYPE);
        if (properties.isTokenEnabled()) {
            parameters.put("access_token", getAccessToken());
        }

        copyOptional(parameters, args, "taskId");
        copyOptional(parameters, args, "minScore");
        copyOptional(parameters, args, "topK");
        copyOptional(parameters, args, "retrieveMethod");
        copyOptional(parameters, args, "embeddingWeight");
        copyOptional(parameters, args, "keywordWeight");
        copyOptional(parameters, args, "timeWeight");
        copyOptional(parameters, args, "secName");
        copyOptional(parameters, args, "secCode");
        copyOptional(parameters, args, "secCategory");
        copyOptional(parameters, args, "socket");
        copyOptional(parameters, args, "announcementMinCode");
        copyOptional(parameters, args, "startTime");
        copyOptional(parameters, args, "endTime");

        Map<String, Object> response =
            properties.isTokenEnabled() ? postForm(properties.getSearchPath(), parameters)
                : postJson(properties.getSearchPath(), parameters);
        log.info("公告库结果：{}", response);
        return transformSearchResponse(response);
    }

    private synchronized String getAccessToken() {
        if (accessToken != null && Instant.now().isBefore(tokenExpiresAt.minusSeconds(10))) {
            return accessToken;
        }

        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "client_credentials");
        form.put("client_id", properties.getAccessKey());
        form.put("client_secret", properties.getAccessSecret());

        Map<String, Object> response = postForm(properties.getTokenPath(), form);
        Object token = response.get("access_token");
        if (token == null || stringValue(token).isBlank()) {
            throw new IllegalStateException("获取公告库访问 token 失败：" + response);
        }

        int expiresIn = intValue(response.get("expires_in"), 3600);
        accessToken = stringValue(token);
        tokenExpiresAt = Instant.now().plusSeconds(expiresIn);
        return accessToken;
    }

    private Map<String, Object> postForm(String path, Map<String, ?> form) {
        return post(path, "application/x-www-form-urlencoded; charset=UTF-8", encodeForm(form),
            form);
    }

    private Map<String, Object> postJson(String path, Map<String, ?> body) {
        try {
            return post(path, "application/json; charset=UTF-8",
                objectMapper.writeValueAsString(body), body);
        } catch (JacksonException e) {
            log.error("公告库接口 JSON 请求体序列化失败：{}", e.getMessage(), e);
            throw new IllegalStateException("公告库接口 JSON 请求体序列化失败：" + e.getMessage(),
                e);
        }
    }

    private Map<String, Object> post(String path, String contentType, String body,
        Map<String, ?> parameters) {
        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(resolveUrl(path)))
            .timeout(Duration.ofSeconds(12)).header("Content-Type", contentType)
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();

        try {
            log.info("公告库接口：{}", request);
            log.info("公告库接口入参：{}", parameters);
            HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.error("公库接口状态异常，statusCode: {}", response.statusCode());
                throw new IllegalStateException(
                    "公告库接口 HTTP 状态异常：" + response.statusCode() + "，响应："
                        + response.body());
            }
            return objectMapper.readValue(response.body(), new TypeReference<>() {
            });
        } catch (IOException e) {
            log.error("公库接口异常：{}", e.getMessage(), e);
            throw new IllegalStateException("公告库接口响应解析失败：" + e.getMessage(), e);
        } catch (JacksonException e) {
            log.error("公库接口响应解析失败：{}", e.getMessage(), e);
            throw new IllegalStateException("公告库接口响应解析失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            log.error("公库接口异常：{}", e.getMessage(), e);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("公告库接口调用被中断", e);
        }
    }

    private String transformSearchResponse(Map<String, Object> response) {
        Object status = response.get("status");
        if (status != null && intValue(status, -1) != 200) {
            String message = stringValue(response.get("message"));
            return "公告库检索失败：" + (message.isBlank() ? "下游接口返回异常" : message);
        }

        List<?> records;
        Object recordsObj = response.get("records");
        if (recordsObj instanceof List<?> legacyRecords) {
            records = legacyRecords;
        } else if (response.containsKey("result")) {
            Object resultObj = response.get("result");
            if (resultObj == null) {
                records = List.of();
            } else if (resultObj instanceof List<?> resultRecords) {
                records = resultRecords;
            } else {
                return "公告库检索失败：" + response;
            }
        } else {
            return "公告库检索失败：" + response;
        }
        log.info("公告库：查询数据条数：{}", records.size());
        if (records.isEmpty()) {
            return "[]";
        }

        Object first = records.getFirst();
        if (first instanceof Map<?, ?> firstRecord && firstRecord.containsKey("status")) {
            String message = stringValue(firstRecord.get("message"));
            return "公告库检索失败：" + (message.isBlank() ? "下游接口返回异常" : message);
        }

        Map<String, AnnouncementRecord> grouped = new LinkedHashMap<>();
        for (Object recordObj : records) {
            if (!(recordObj instanceof Map<?, ?> record)) {
                continue;
            }
            String announcementDate = stringValue(record.get("announcementDate"));
            String fileName = stringValue(record.get("fileName"));
            String key = announcementDate + fileName;
            AnnouncementRecord item = grouped.computeIfAbsent(key,
                ignored -> new AnnouncementRecord(stringValue(record.get("fileId")), fileName,
                    announcementDate, stringValue(record.get("secName")),
                    stringValue(record.get("secCode")), stringValue(record.get("pdfUrl")),
                    stringValue(record.get("announcementType"))));
            String content = stringValue(record.get("content"));
            if (!content.isBlank()) {
                item.contents().add(content);
            }
        }

        if (grouped.isEmpty()) {
            return "[]";
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (AnnouncementRecord item : grouped.values()) {
            Map<String, Object> output = new LinkedHashMap<>();
            output.put("fileName", item.fileName());
            output.put("secCode", item.secCode());
            output.put("secName", item.secName());
            output.put("announcementDate", item.announcementDate());
            output.put("fileId", item.fileId());
            output.put("contents", List.copyOf(item.contents()));
            output.put("pdfUrl", previewUrl(item.pdfUrl(), item.fileName()));
            output.put("announcementType", item.announcementType());
            result.add(output);
        }
        return writeJson(result);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new IllegalStateException("公告库结果 JSON 序列化失败：" + e.getMessage(), e);
        }
    }

    private String previewUrl(String pdfUrl, String fileName) {
        if (pdfUrl.isBlank()) {
            return "";
        }
        return UriComponentsBuilder.fromUriString(properties.getDocumentPreviewUrl())
            .queryParam("url", pdfUrl).queryParam("title", fileName)
            .queryParam("type", ANNOUNCEMENT_DOCUMENT_TYPE).build().encode().toUriString();
    }

    private void copyOptional(Map<String, Object> parameters, Map<String, Object> args,
        String key) {
        Object value = args.get(key);
        if (value == null) {
            return;
        }
        String text = stringValue(value);
        if (!text.isBlank()) {
            parameters.put(key, value instanceof String ? text : value);
        }
    }

    private String encodeForm(Map<String, ?> form) {
        List<String> pairs = new ArrayList<>();
        for (Map.Entry<String, ?> entry : form.entrySet()) {
            pairs.add(
                URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(
                    Objects.toString(entry.getValue(), ""), StandardCharsets.UTF_8));
        }
        return String.join("&", pairs);
    }

    private String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("cninfo.base-url 未配置");
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    String resolveUrl(String path) {
        if (path == null || path.isBlank()) {
            throw new IllegalStateException("cninfo 接口路径未配置");
        }
        URI pathUri = URI.create(path);
        if (pathUri.isAbsolute()) {
            return path;
        }
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        return trimTrailingSlash(properties.getBaseUrl()) + normalizedPath;
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private int intValue(Object value, int defaultValue) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(stringValue(value));
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private record AnnouncementRecord(String fileId, String fileName, String announcementDate,
                                      String secName, String secCode, String pdfUrl,
                                      String announcementType, List<String> contents) {

        private AnnouncementRecord(String fileId, String fileName, String announcementDate,
            String secName, String secCode, String pdfUrl, String announcementType) {
            this(fileId, fileName, announcementDate, secName, secCode, pdfUrl, announcementType,
                new ArrayList<>());
        }
    }
}
