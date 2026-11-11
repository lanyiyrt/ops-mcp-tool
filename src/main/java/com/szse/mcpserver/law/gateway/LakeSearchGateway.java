package com.szse.mcpserver.law.gateway;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import com.szse.mcpserver.law.model.LawModels.TaggedQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.szse.mcpserver.law.model.LawModels.mutableMap;

@Service
@RequiredArgsConstructor
@Slf4j
public class LakeSearchGateway {
    private static final Pattern FILE_SUFFIX = Pattern.compile(
        "\\.(doc|docx|pdf|pptx|ppt|xlsx|xls|csv|wps|png|jpg|jpeg|bmp|gif|tiff|tif|webp|pcx|ico|psd|dps|et|txt|ofd|md)$",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern FILE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern SEARCH_TEXT = Pattern.compile("《(.*)》(.*)", Pattern.DOTALL);

    private final LawKnowledgeProperties properties;
    private final LawHttpClient http;
    private final ResourceLoader resourceLoader;
    private final ObjectMapper objectMapper;
    private volatile Map<String, Object> mockSearchResponse;
    private volatile Map<String, Object> mockFileSearchResponse;

    public List<Map<String, Object>> search(
        TaggedQuery taggedQuery, List<String> selectedTags, String repositoryId, int topN,
        boolean includeDefaultTags) {
        return search(taggedQuery, selectedTags, repositoryId, topN, includeDefaultTags,
            null);
    }

    public List<Map<String, Object>> search(
        TaggedQuery taggedQuery, List<String> selectedTags, String repositoryId, int topN,
        boolean includeDefaultTags, Map<String, String> headers) {
        List<String> tags = new ArrayList<>();
        if (!taggedQuery.tags().isEmpty()) {
            tags.addAll(taggedQuery.tags());
        } else if (selectedTags != null) {
            tags.addAll(selectedTags);
        }
        if (includeDefaultTags) {
            tags.addAll(properties.getLakeSearch().getDefaultTags());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("repo_id", repositoryId);
        body.put("content", taggedQuery.query());
        body.put("page_num", 1);
        body.put("page_size", topN);
        body.put("filter_string", buildTagsFilter(tags));

        log.info("LakeSearch 检索开始，query={}, repoId={}, topN={}, filter={}", taggedQuery.query(),
            repositoryId, topN, body.get("filter_string"));
        Map<String, Object> response;
        if (mockEnabled()) {
            response = loadMockSearchResponse();
            log.info("LakeSearch Mock 命中，resource={}",
                properties.getLakeSearch().getMockResource());
        } else {
            response = http.postOnce(properties.getLakeSearch().searchUrl(), body,
                resolveHeaders(headers));
        }
        List<Map<String, Object>> chunks = mapList(response.get("doc_list"));
        chunks.forEach(chunk -> {
            chunk.putIfAbsent("chunk_id", "defaultchunkid");
            chunk.put("sub_query", taggedQuery.query());
        });
        log.info("LakeSearch 检索结束，query={}, chunks={}", taggedQuery.query(), chunks.size());
        return chunks;
    }

    public List<Map<String, Object>> getCorrelatedContext(
        List<Map<String, Object>> inputChunks, String repositoryId, int contextLimit) {
        return getCorrelatedContext(inputChunks, repositoryId, contextLimit, null);
    }

    public List<Map<String, Object>> getCorrelatedContext(
        List<Map<String, Object>> inputChunks, String repositoryId, int contextLimit,
        Map<String, String> headers) {
        if (mockEnabled()) {
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> source : inputChunks) {
                Map<String, Object> chunk = new LinkedHashMap<>(source);
                String subtitle = string(chunk.get("subtitle"));
                int titleSeparator = subtitle.indexOf('\n');
                String sectionTitle =
                    titleSeparator >= 0 ? subtitle.substring(titleSeparator + 1).strip() : subtitle;
                String content = string(chunk.get("content"));
                chunk.put("extended_content",
                    sectionTitle.isBlank() ? content : sectionTitle + "\n" + content);
                result.add(chunk);
            }
            log.info("LakeSearch Mock 关联上下文完成，chunks={}", result.size());
            return result;
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> source : inputChunks) {
            Map<String, Object> chunk = new LinkedHashMap<>(source);
            try {
                String fileId = string(chunk.get("file_id"));
                List<Map<String, Object>> docs = getAllDocs(fileId, headers);
                expandChunkContext(chunk, docs, contextLimit);
            } catch (Exception e) {
                log.warn("关联片段失败，保留原片段，chunkId={}, error={}", chunk.get("chunk_id"),
                    e.getMessage());
            }
            result.add(chunk);
        }
        return result;
    }

    public LakeSearchFile findDocument(String repositoryId, String fileName) {
        return findDocument(repositoryId, fileName, null);
    }

    public LakeSearchFile findDocument(
        String repositoryId, String fileName, Map<String, String> headers) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("待查询的文档名称不能为空");
        }
        Map<String, Object> query =
            Map.of("file_name", fileName.strip(), "page_num", 1, "page_size", 10);
        long startedNanos = System.nanoTime();
        Map<String, Object> response;
        try {
            if (mockEnabled()) {
                log.info("LakeSearch 文档查询调用前，target={}, repoId={}, request={}",
                    properties.getLakeSearch().getMockFileSearchResource(), repositoryId, query);
                response = loadMockFileSearchResponse();
            } else {
                String url =
                    properties.getLakeSearch().apiBase() + "/" + repositoryId + "/files/search";
                log.info("LakeSearch 文档查询调用前，target={}, repoId={}, request={}", url,
                    repositoryId, query);
                response = http.get(url, query, resolveHeaders(headers));
            }
        } catch (RuntimeException e) {
            log.error(
                "LakeSearch 文档查询调用后，repoId={}, request={}, durationMs={}, error={}",
                repositoryId, query, elapsedMillis(startedNanos), e.getMessage(), e);
            throw e;
        }
        log.info(
            "LakeSearch 文档查询调用后，repoId={}, request={}, durationMs={}, response={}",
            repositoryId, query, elapsedMillis(startedNanos), response);
        List<Map<String, Object>> matches = mapList(response.get("files")).stream()
            .filter(file -> !string(file.get("id")).isBlank())
            .filter(file -> fileNameRank(string(file.get("name")), fileName) < 3)
            .sorted(Comparator
                .comparingInt((Map<String, Object> file) ->
                    "SUCCESS".equalsIgnoreCase(string(file.get("status"))) ? 0 : 1)
                .thenComparing(Comparator.comparingLong(
                    (Map<String, Object> file) -> longValue(file.get("size"), 0)).reversed())
                .thenComparingInt(file ->
                    fileNameRank(string(file.get("name")), fileName))
                .thenComparing(Comparator.comparingLong(
                    (Map<String, Object> file) -> longValue(file.get("create_time"), 0)).reversed()))
            .toList();
        if (matches.isEmpty()) {
            throw new IllegalStateException("LakeSearch 未找到文档：" + fileName);
        }

        Map<String, Object> file = matches.getFirst();
        LakeSearchFile result = new LakeSearchFile(
            string(file.get("id")),
            string(file.get("name")),
            string(file.get("type")),
            string(file.get("status")),
            longValue(file.get("size"), 0),
            longValue(file.get("create_time"), 0));
        log.info("LakeSearch 文档查询结果选择完成，queryName={}, result={}", fileName, result);
        return result;
    }

    public byte[] downloadDocument(String fileId) {
        return downloadDocument(fileId, null);
    }

    /**
     * Opens a document download for the ordinary HTTP endpoint. The configured LakeSearch
     * credentials are always used; only explicitly supported transport headers may be forwarded
     * from the caller.
     */
    public DocumentDownload openDocumentDownload(
        String fileId, Map<String, String> forwardedHeaders) {
        validateFileId(fileId);
        long startedNanos = System.nanoTime();
        if (mockEnabled()) {
            Resource resource = resolveMockDownloadResource(fileId);
            try {
                Map<String, List<String>> responseHeaders = new LinkedHashMap<>();
                String filename = resource.getFilename();
                MediaType contentType = filename == null
                    ? MediaType.APPLICATION_OCTET_STREAM
                    : MediaTypeFactory.getMediaType(filename)
                        .orElse(MediaType.APPLICATION_OCTET_STREAM);
                responseHeaders.put(HttpHeaders.CONTENT_TYPE, List.of(contentType.toString()));
                responseHeaders.put(HttpHeaders.CONTENT_LENGTH,
                    List.of(String.valueOf(resource.contentLength())));
                if (filename != null && !filename.isBlank()) {
                    responseHeaders.put(HttpHeaders.CONTENT_DISPOSITION, List.of(
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8)
                            .build().toString()));
                }
                log.info(
                    "LakeSearch Mock 流式文档下载已打开，fileId={}, bytes={}, durationMs={}",
                    fileId, resource.contentLength(), elapsedMillis(startedNanos));
                return new DocumentDownload(200, responseHeaders, resource.getInputStream());
            } catch (IOException e) {
                throw new IllegalStateException("读取 LakeSearch Mock 下载文件失败：" + fileId, e);
            }
        }

        String url = downloadUrl(fileId);
        Map<String, String> requestHeaders = new LinkedHashMap<>(http.lakeHeaders());
        copyForwardedHeader(forwardedHeaders, requestHeaders, HttpHeaders.RANGE);
        copyForwardedHeader(forwardedHeaders, requestHeaders, HttpHeaders.IF_RANGE);
        copyForwardedHeader(forwardedHeaders, requestHeaders, "X-Trace-Id");
        log.info("LakeSearch 流式文档下载调用前，target={}, request={fileId={}}", url, fileId);
        LawHttpClient.DownloadResponse response = http.getStream(url, requestHeaders);
        log.info(
            "LakeSearch 流式文档下载响应已打开，fileId={}, status={}, durationMs={}", fileId,
            response.statusCode(), elapsedMillis(startedNanos));
        return new DocumentDownload(response.statusCode(), response.headers(), response.body());
    }

    public byte[] downloadDocument(String fileId, Map<String, String> headers) {
        validateFileId(fileId);
        long startedNanos = System.nanoTime();
        try {
            if (mockEnabled()) {
                boolean knownFile = mapList(loadMockFileSearchResponse().get("files")).stream()
                    .anyMatch(file -> fileId.equals(string(file.get("id"))));
                if (!knownFile) {
                    throw new IllegalStateException("LakeSearch Mock 未找到文档 ID：" + fileId);
                }
                String location =
                    properties.getLakeSearch().getMockDownloadResources().get(fileId);
                if (location == null || location.isBlank()) {
                    location = properties.getLakeSearch().getMockDownloadResource();
                }
                if (location == null || location.isBlank()) {
                    throw new IllegalStateException(
                        "LakeSearch Mock 文档 ID 未配置下载资源：" + fileId);
                }
                log.info("LakeSearch 文档下载调用前，target={}, request={fileId={}}", location,
                    fileId);
                Resource resource = resolveMockResource(location);
                if (!resource.exists()) {
                    throw new IllegalStateException("LakeSearch Mock 下载文件不存在：" + location);
                }
                try (InputStream input = resource.getInputStream()) {
                    byte[] content = input.readAllBytes();
                    log.info(
                        "LakeSearch 文档下载调用后，request={fileId={}}, "
                            + "result={bytes={}, sha256={}}, durationMs={}",
                        fileId, content.length, sha256(content), elapsedMillis(startedNanos));
                    return content;
                } catch (IOException e) {
                    throw new IllegalStateException(
                        "读取 LakeSearch Mock 下载文件失败：" + location, e);
                }
            }
            String url = downloadUrl(fileId);
            log.info("LakeSearch 文档下载调用前，target={}, request={fileId={}}", url, fileId);
            byte[] content = http.getBytes(url, resolveHeaders(headers));
            log.info(
                "LakeSearch 文档下载调用后，request={fileId={}}, "
                    + "result={bytes={}, sha256={}}, durationMs={}",
                fileId, content.length, sha256(content), elapsedMillis(startedNanos));
            return content;
        } catch (RuntimeException e) {
            log.error("LakeSearch 文档下载调用后，request={fileId={}}, durationMs={}, error={}",
                fileId, elapsedMillis(startedNanos), e.getMessage(), e);
            throw e;
        }
    }


    private List<Map<String, Object>> findFiles(String repositoryId, List<String> names,
        boolean exactMatch, Map<String, String> headers) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String name : names) {
            if (exactMatch) {
                String url =
                    properties.getLakeSearch().apiBase() + "/" + repositoryId + "/files/search";
                Map<String, Object> response = http.get(url,
                    Map.of("file_name", name, "page_num", 1, "page_size", 10),
                    resolveHeaders(headers));
                List<Map<String, Object>> files = mapList(response.get("files"));
                result.add(files.stream().filter(file -> string(file.get("name")).contains(name))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("LakeSearch 未找到文件：" + name)));
            } else {
                Map<String, Object> body = Map.of(
                    "repo_id", repositoryId, "content", name, "page_num", 1, "page_size", 10,
                    "scope", "doc", "extra_repo_ids", List.of());
                List<Map<String, Object>> docs = mapList(
                    http.post(properties.getLakeSearch().searchUrl(), body,
                            resolveHeaders(headers))
                        .get("doc_list"));
                if (docs.isEmpty()) {
                    throw new IllegalStateException("LakeSearch 未找到文件：" + name);
                }
                result.add(docs.stream()
                    .filter(doc -> removeSuffix(string(doc.get("fileName"))).equals(name))
                    .findFirst().orElse(docs.getFirst()));
            }
        }
        return result;
    }


    private List<Map<String, Object>> getFullTextByFileName(
        String repositoryId, List<String> names, boolean exactMatch,
        Map<String, String> headers) {
        List<Map<String, Object>> files = findFiles(repositoryId, names, exactMatch, headers);
        for (Map<String, Object> file : files) {
            String fileId =
                file.containsKey("file_id") ? string(file.get("file_id")) : string(file.get("id"));
            List<Map<String, Object>> docs = getAllDocs(fileId, headers);
            StringBuilder text = new StringBuilder();
            String fileName = string(file.getOrDefault("name", file.getOrDefault("fileName", "")));
            if (!fileName.isBlank()) {
                text.append(fileName).append('\n');
            }
            String lastTitle = "";
            for (Map<String, Object> doc : docs) {
                String title = string(doc.get("title"));
                if (!title.equals(lastTitle) && !title.isBlank()) {
                    text.append(title).append('\n');
                }
                String content = string(doc.get("content"));
                if (!content.isBlank()) {
                    text.append(content).append('\n');
                }
                lastTitle = title;
            }
            file.put("extended_content", text.toString().trim());
        }
        return files;
    }

    public String getContextBySearchText(String repositoryId, String searchText) {
        return getContextBySearchText(repositoryId, searchText, null);
    }

    public String getContextBySearchText(String repositoryId, String searchText,
        Map<String, String> headers) {
        Matcher matcher = SEARCH_TEXT.matcher(searchText);
        if (!matcher.find()) {
            return "";
        }
        String fileName = matcher.group(1);
        String targetTitle = normalizeChineseSection(matcher.group(2));
        if (mockEnabled()) {
            return getMockContextBySearchText(fileName, targetTitle);
        }
        if (targetTitle.isBlank()) {
            List<Map<String, Object>> files = getFullTextByFileName(repositoryId,
                List.of(fileName), false, headers);
            return files.isEmpty() ? "" : string(files.getFirst().get("extended_content"));
        }
        Map<String, Object> file = findFiles(repositoryId, List.of(fileName), false, headers)
            .getFirst();
        String fileId = string(file.get("file_id"));
        List<Map<String, Object>> docs = getAllDocs(fileId, headers);
        List<Map<String, Object>> matches = docs.stream()
            .filter(doc -> normalizeChineseSection(string(doc.get("title"))).contains(targetTitle))
            .toList();
        if (matches.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> doc : matches) {
            text.append(string(doc.get("title"))).append('\n').append(string(doc.get("content")))
                .append('\n');
        }
        return text.toString().trim();
    }


    private List<Map<String, Object>> getAllDocs(String fileId, Map<String, String> headers) {
        String url = properties.getLakeSearch().apiBase() + "/files/" + fileId + "/docs";
        int page = 1;
        int pageSize = properties.getLakeSearch().getMaxPageSize();
        List<Map<String, Object>> result = new ArrayList<>();
        while (true) {
            Map<String, Object> response = http.get(url,
                Map.of("page_num", page, "page_size", pageSize), resolveHeaders(headers));
            List<Map<String, Object>> docs = mapList(response.get("docs"));
            result.addAll(docs);
            int total = intValue(response.get("total"), result.size());
            if (result.size() >= total || docs.isEmpty()) {
                break;
            }
            page++;
        }
        result.sort(Comparator.comparingInt(doc -> intValue(doc.get("component_num"), 0)));
        return result;
    }

    private String getMockContextBySearchText(String fileName, String targetTitle) {
        String normalizedFileName = normalizeFileName(fileName);
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> chunk : mapList(loadMockSearchResponse().get("doc_list"))) {
            String chunkFileName = normalizeFileName(string(chunk.get("title")));
            if (!chunkFileName.contains(normalizedFileName) && !normalizedFileName.contains(
                chunkFileName)) {
                continue;
            }

            String subtitle = string(chunk.get("subtitle"));
            int titleSeparator = subtitle.indexOf('\n');
            String sectionTitle =
                titleSeparator >= 0 ? subtitle.substring(titleSeparator + 1).strip() : subtitle;
            if (!targetTitle.isBlank() && !normalizeChineseSection(sectionTitle).contains(
                targetTitle)) {
                continue;
            }

            if (!sectionTitle.isBlank()) {
                text.append(sectionTitle).append('\n');
            }
            String content = string(chunk.get("content"));
            if (!content.isBlank()) {
                text.append(content).append('\n');
            }
        }
        String result = text.toString().trim();
        log.info("LakeSearch Mock 原文检索完成，fileName={}, targetTitle={}, chars={}", fileName,
            targetTitle, result.length());
        return result;
    }

    private Map<String, Object> loadMockSearchResponse() {
        Map<String, Object> cached = mockSearchResponse;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (mockSearchResponse != null) {
                return mockSearchResponse;
            }
            String location = properties.getLakeSearch().getMockResource();
            Resource resource = resolveMockResource(location);
            if (!resource.exists()) {
                throw new IllegalStateException("LakeSearch Mock 资源不存在：" + location);
            }
            try (InputStream input = resource.getInputStream()) {
                Map<String, Object> response = objectMapper.readValue(input, new TypeReference<>() {
                });
                if (!(response.get("doc_list") instanceof List<?>)) {
                    throw new IllegalStateException(
                        "LakeSearch Mock 响应缺少 doc_list：" + location);
                }
                mockSearchResponse = response;
                return response;
            } catch (IOException e) {
                throw new IllegalStateException("读取 LakeSearch Mock 资源失败：" + location, e);
            }
        }
    }

    private void expandChunkContext(Map<String, Object> chunk, List<Map<String, Object>> docs,
        int contextLimit) {
        String subtitle = string(chunk.get("subtitle"));
        if (subtitle.isBlank() || !subtitle.contains("\n")) {
            chunk.put("extended_content", string(chunk.get("content")));
            return;
        }
        String fileName = subtitle.substring(0, subtitle.indexOf('\n'));
        String title = subtitle.substring(subtitle.indexOf('\n') + 1)
            .replaceFirst("\\(\\d+\\)$", "");
        int targetComponent = intValue(chunk.get("component_num"), -1);
        int targetIndex = 0;
        for (int i = 0; i < docs.size(); i++) {
            if (intValue(docs.get(i).get("component_num"), -2) == targetComponent) {
                targetIndex = i;
                break;
            }
        }
        List<String> contents = new ArrayList<>();
        int length = title.length();
        for (int i = targetIndex; i >= 0; i--) {
            Map<String, Object> doc = docs.get(i);
            if (!sameTitle(doc, fileName, title) || (contextLimit > 0 && length > contextLimit
                && i != targetIndex)) {
                break;
            }
            String content = string(doc.get("content"));
            contents.addFirst(content);
            length += content.length();
        }
        for (int i = targetIndex + 1; i < docs.size(); i++) {
            Map<String, Object> doc = docs.get(i);
            if (!sameTitle(doc, fileName, title) || (contextLimit > 0 && length > contextLimit)) {
                break;
            }
            String content = string(doc.get("content"));
            contents.add(content);
            length += content.length();
        }
        chunk.put("extended_content", title + "\n" + String.join("\n", contents));
    }

    private boolean sameTitle(Map<String, Object> doc, String fileName, String targetTitle) {
        String title = string(doc.get("title"));
        String cleaned =
            title.startsWith(fileName) ? title.substring(fileName.length()).strip() : title;
        cleaned = cleaned.replaceFirst("\\(\\d+\\)$", "");
        return cleaned.contains(targetTitle) || targetTitle.contains(cleaned);
    }

    private String buildTagsFilter(List<String> tags) {
        return "tags:(" + tags.stream().filter(tag -> tag != null && !tag.isBlank())
            .distinct().map(tag -> "\"" + tag + "\"").reduce((a, b) -> a + " OR " + b).orElse("")
            + ")";
    }

    private boolean mockEnabled() {
        return properties.getLakeSearch().isMockEnabled();
    }

    private Map<String, String> resolveHeaders(Map<String, String> configuredHeaders) {
        return configuredHeaders == null ? http.lakeHeaders() : configuredHeaders;
    }

    private static String normalizeChineseSection(String value) {
        String result = value == null ? "" : value.replaceAll("\\s+", "");
        String[] chinese = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十",
            "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九"};
        for (int i = chinese.length - 1; i >= 0; i--) {
            result = result.replace(chinese[i], String.valueOf(i));
        }
        return result;
    }

    private static String normalizeFileName(String value) {
        return removeSuffix(string(value)).replace('*', '_')
            .replaceAll("[《》〈〉「」『』“”\"']", "")
            .replaceAll("\\s+", "");
    }

    private static int fileNameRank(String actualName, String requestedName) {
        String actual = string(actualName).strip();
        String requested = string(requestedName).strip();
        if (actual.equalsIgnoreCase(requested)) {
            return 0;
        }
        String normalizedActual = normalizeFileName(actual);
        String normalizedRequested = normalizeFileName(requested);
        if (normalizedActual.equalsIgnoreCase(normalizedRequested)) {
            return 1;
        }
        if (!normalizedRequested.isBlank()
            && (normalizedActual.contains(normalizedRequested)
            || normalizedRequested.contains(normalizedActual))) {
            return 2;
        }
        return 3;
    }

    private static String removeSuffix(String name) {
        return FILE_SUFFIX.matcher(name).replaceFirst("");
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(string(value));
        } catch (Exception e) {
            return fallback;
        }
    }

    private Map<String, Object> loadMockFileSearchResponse() {
        Map<String, Object> cached = mockFileSearchResponse;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (mockFileSearchResponse != null) {
                return mockFileSearchResponse;
            }
            String location = properties.getLakeSearch().getMockFileSearchResource();
            Resource resource = resolveMockResource(location);
            if (!resource.exists()) {
                throw new IllegalStateException("LakeSearch 文档查询 Mock 资源不存在：" + location);
            }
            try (InputStream input = resource.getInputStream()) {
                Map<String, Object> response = objectMapper.readValue(input, new TypeReference<>() {
                });
                if (!(response.get("files") instanceof List<?>)) {
                    throw new IllegalStateException(
                        "LakeSearch 文档查询 Mock 响应缺少 files：" + location);
                }
                mockFileSearchResponse = response;
                return response;
            } catch (IOException e) {
                throw new IllegalStateException(
                    "读取 LakeSearch 文档查询 Mock 资源失败：" + location, e);
            }
        }
    }

    private Resource resolveMockResource(String location) {
        return location != null && location.startsWith("classpath:")
            ? new ClassPathResource(location.substring("classpath:".length()),
            LakeSearchGateway.class.getClassLoader())
            : resourceLoader.getResource(location);
    }

    private Resource resolveMockDownloadResource(String fileId) {
        boolean knownFile = mapList(loadMockFileSearchResponse().get("files")).stream()
            .anyMatch(file -> fileId.equals(string(file.get("id"))));
        if (!knownFile) {
            throw new IllegalStateException("LakeSearch Mock 未找到文档 ID：" + fileId);
        }
        String location = properties.getLakeSearch().getMockDownloadResources().get(fileId);
        if (location == null || location.isBlank()) {
            location = properties.getLakeSearch().getMockDownloadResource();
        }
        if (location == null || location.isBlank()) {
            throw new IllegalStateException("LakeSearch Mock 文档 ID 未配置下载资源：" + fileId);
        }
        Resource resource = resolveMockResource(location);
        if (!resource.exists()) {
            throw new IllegalStateException("LakeSearch Mock 下载文件不存在：" + location);
        }
        return resource;
    }

    private String downloadUrl(String fileId) {
        return UriComponentsBuilder.fromUriString(properties.getLakeSearch().apiBase())
            .pathSegment("files", fileId)
            .build()
            .encode()
            .toUriString();
    }

    private static void validateFileId(String fileId) {
        if (fileId == null || !FILE_ID.matcher(fileId).matches()) {
            throw new IllegalArgumentException("待下载的文档 ID 格式不合法");
        }
    }

    private static void copyForwardedHeader(
        Map<String, String> source, Map<String, String> target, String headerName) {
        if (source == null || source.isEmpty()) {
            return;
        }
        source.forEach((name, value) -> {
            if (name != null && name.equalsIgnoreCase(headerName)
                && value != null && !value.isBlank()) {
                target.put(headerName, value);
            }
        });
    }

    private static long longValue(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(string(value));
        } catch (Exception e) {
            return fallback;
        }
    }

    private static long elapsedMillis(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (Exception e) {
            throw new IllegalStateException("计算下载文档 SHA-256 失败", e);
        }
    }

    private static List<Map<String, Object>> mapList(Object value) {
        if (!(value instanceof List<?> list)) {
            return new ArrayList<>();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        list.forEach(item -> result.add(mutableMap(item)));
        return result;
    }

    public record LakeSearchFile(
        String id, String name, String type, String status, long size, long createTime) {
    }

    public record DocumentDownload(
        int statusCode, Map<String, List<String>> headers, InputStream body)
        implements AutoCloseable {

        public DocumentDownload {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            body = body == null ? InputStream.nullInputStream() : body;
        }

        @Override
        public void close() throws IOException {
            body.close();
        }
    }
}
