package com.szse.mcpserver.law.gateway;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.net.SocketTimeoutException;
import java.net.URLConnection;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@Slf4j
public class LawHttpClient {
    private final LawKnowledgeProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final SSLSocketFactory insecureLakeSslSocketFactory;

    public LawHttpClient(
        LawKnowledgeProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.insecureLakeSslSocketFactory = buildInsecureLakeSslSocketFactory(properties);
        if (properties.getLakeSearch().isInsecureSkipTlsVerify()) {
            log.warn(
                "LakeSearch TLS 证书及主机名校验已关闭，仅应在无法修复服务端证书的受控环境中使用");
        }
    }

    public Map<String, Object> get(String url, Map<String, ?> query, Map<String, String> headers) {
        return exchangeJson("GET", appendQuery(url, query), null, headers);
    }

    public byte[] getBytes(String url, Map<String, String> headers) {
        int attempts = Math.max(1, properties.getRetryCount());
        if (isInsecureLakeSearchRequest(url)) {
            return exchangeInsecureLakeBytes(url, headers, attempts);
        }
        HttpRequest request = requestBuilder(url, headers).GET().build();
        return send(request, HttpResponse.BodyHandlers.ofByteArray(), attempts).body();
    }

    /**
     * Opens a downstream response without buffering its body. Non-success HTTP responses are
     * returned to the caller as-is so an HTTP-facing gateway can preserve their status and body.
     */
    public DownloadResponse getStream(String url, Map<String, String> headers) {
        int attempts = Math.max(1, properties.getRetryCount());
        RuntimeException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                DownloadResponse response = isInsecureLakeSearchRequest(url)
                    ? openInsecureLakeStream(url, headers)
                    : openHttpClientStream(url, headers);
                if (!isRetryableDownloadStatus(response.statusCode()) || attempt == attempts) {
                    return response;
                }
                response.close();
                last = new DownstreamConnectionException(
                    "LakeSearch 下载接口暂时不可用，status=" + response.statusCode());
            } catch (HttpTimeoutException | SocketTimeoutException e) {
                last = new DownstreamTimeoutException("LakeSearch 下载接口调用超时", e);
            } catch (IOException e) {
                last = new DownstreamConnectionException("LakeSearch 下载接口调用失败", e);
            }
            if (attempt < attempts) {
                log.warn("LakeSearch 流式下载失败，准备重试 uri={}, attempt={}/{}", url, attempt,
                    attempts);
            }
        }
        throw last == null
            ? new DownstreamConnectionException("LakeSearch 下载接口调用失败")
            : last;
    }

    public Map<String, Object> post(String url, Object body, Map<String, String> headers) {
        return exchangeJson("POST", url, body, headers, Math.max(1, properties.getRetryCount()));
    }

    public Map<String, Object> postOnce(String url, Object body, Map<String, String> headers) {
        return exchangeJson("POST", url, body, headers, 1);
    }

    public Map<String, Object> postOnce(
        String url, Object body, Map<String, String> headers, Duration requestTimeout) {
        return exchangeJson("POST", url, body, headers, 1, requestTimeout, true);
    }

    public Map<String, String> lakeHeaders() {
        LawKnowledgeProperties.LakeSearch lake = properties.getLakeSearch();
        return lakeHeaders(lake.getUsername(), lake.getPassword());
    }

    public Map<String, String> lakeHeaders(String username, String password) {
        LawKnowledgeProperties.LakeSearch lake = properties.getLakeSearch();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("X-Auth-Token", "");
        if (lake.getCookie() != null && !lake.getCookie().isBlank()) {
            headers.put("Cookie", lake.getCookie());
        }
        headers.put("Authorization", basic(username, password));
        return headers;
    }

    public String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    public <T> T readJson(String value, TypeReference<T> type) {
        try {
            return objectMapper.readValue(value, type);
        } catch (JacksonException e) {
            throw new IllegalStateException("JSON 反序列化失败", e);
        }
    }

    public ObjectMapper objectMapper() {
        return objectMapper;
    }

    private Map<String, Object> exchangeJson(
        String method, String url, Object body, Map<String, String> headers) {
        return exchangeJson(method, url, body, headers, Math.max(1, properties.getRetryCount()));
    }

    private Map<String, Object> exchangeJson(
        String method, String url, Object body, Map<String, String> headers, int attempts) {
        return exchangeJson(method, url, body, headers, attempts, properties.requestTimeout(),
            false);
    }

    private Map<String, Object> exchangeJson(
        String method, String url, Object body, Map<String, String> headers, int attempts,
        Duration requestTimeout, boolean enforceHardTimeout) {
        if (isInsecureLakeSearchRequest(url)) {
            return exchangeInsecureLakeJson(method, url, body, headers, attempts);
        }
        HttpRequest.BodyPublisher publisher = body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(writeJson(body), StandardCharsets.UTF_8);
        HttpRequest request = requestBuilder(url, headers, requestTimeout)
            .method(method, publisher)
            .build();
        HttpResponse.BodyHandler<String> handler =
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8);
        HttpResponse<String> response = enforceHardTimeout
            ? sendWithHardTimeout(request, handler, requestTimeout)
            : send(request, handler, attempts);
        try {
            return objectMapper.readValue(response.body(), new TypeReference<>() {
            });
        } catch (JacksonException e) {
            throw new IllegalStateException(
                "下游接口响应不是合法 JSON，url=" + url + "，body=" + response.body(), e);
        }
    }

    private Map<String, Object> exchangeInsecureLakeJson(
        String method, String url, Object body, Map<String, String> headers, int attempts) {
        String requestBody = body == null ? null : writeJson(body);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                log.info("LakeSearch 下游接口 method={}, uri={}, body={}, attempt={}/{}", method,
                    url, requestBody, attempt, attempts);
                log.info("LakeSearch 下游接口入参：{}", body);
                RawResponse response = sendInsecureLakeRequest(method, url, requestBody, headers);
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    return objectMapper.readValue(
                        new String(response.body(), StandardCharsets.UTF_8), new TypeReference<>() {
                        });
                }
                last = new IllegalStateException(
                    "下游接口 HTTP 状态异常：" + response.statusCode() + "，uri=" + url);
            } catch (IOException e) {
                last = new IllegalStateException("下游接口调用失败：" + url + "，" + e.getMessage(),
                    e);
            }
            log.warn("LakeSearch 下游接口调用失败，准备重试 method={}, uri={}, attempt={}/{}",
                method, url, attempt, attempts);
        }
        throw last == null ? new IllegalStateException("下游接口调用失败：" + url) : last;
    }

    private byte[] exchangeInsecureLakeBytes(
        String url, Map<String, String> headers, int attempts) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                log.info("LakeSearch 文档下载 uri={}, attempt={}/{}", url, attempt, attempts);
                RawResponse response = sendInsecureLakeRequest("GET", url, null, headers);
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    return response.body();
                }
                last = new IllegalStateException(
                    "下游接口 HTTP 状态异常：" + response.statusCode() + "，uri=" + url);
            } catch (IOException e) {
                last = new IllegalStateException("下游接口调用失败：" + url + "，" + e.getMessage(),
                    e);
            }
            log.warn("LakeSearch 文档下载失败，准备重试 uri={}, attempt={}/{}", url, attempt,
                attempts);
        }
        throw last == null ? new IllegalStateException("下游接口调用失败：" + url) : last;
    }

    private DownloadResponse openHttpClientStream(
        String url, Map<String, String> headers) throws IOException, HttpTimeoutException {
        HttpRequest request = requestBuilder(url, headers).GET().build();
        try {
            HttpResponse<InputStream> response =
                httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            return new DownloadResponse(response.statusCode(), response.headers().map(),
                response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DownstreamConnectionException("LakeSearch 下载接口调用被中断", e);
        }
    }

    private DownloadResponse openInsecureLakeStream(
        String url, Map<String, String> headers) throws IOException {
        URLConnection rawConnection = URI.create(url).toURL().openConnection();
        if (!(rawConnection instanceof HttpsURLConnection connection)) {
            throw new IllegalStateException("跳过 TLS 校验仅支持 HTTPS LakeSearch 地址：" + url);
        }
        try {
            connection.setSSLSocketFactory(insecureLakeSslSocketFactory);
            connection.setHostnameVerifier((hostname, session) -> true);
            connection.setConnectTimeout(toMillis(properties.connectTimeout()));
            connection.setReadTimeout(toMillis(properties.requestTimeout()));
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("GET");
            if (headers != null) {
                headers.forEach(connection::setRequestProperty);
            }

            int statusCode = connection.getResponseCode();
            InputStream source = statusCode >= HttpURLConnection.HTTP_BAD_REQUEST
                ? connection.getErrorStream()
                : connection.getInputStream();
            if (source == null) {
                source = InputStream.nullInputStream();
            }
            InputStream body = new DisconnectingInputStream(source, connection);
            Map<String, List<String>> responseHeaders = new LinkedHashMap<>();
            connection.getHeaderFields().forEach((name, values) -> {
                if (name != null && values != null) {
                    responseHeaders.put(name, List.copyOf(values));
                }
            });
            return new DownloadResponse(statusCode, responseHeaders, body);
        } catch (IOException | RuntimeException e) {
            connection.disconnect();
            throw e;
        }
    }

    private RawResponse sendInsecureLakeRequest(
        String method, String url, String body, Map<String, String> headers) throws IOException {
        URLConnection rawConnection = URI.create(url).toURL().openConnection();
        if (!(rawConnection instanceof HttpsURLConnection connection)) {
            throw new IllegalStateException("跳过 TLS 校验仅支持 HTTPS LakeSearch 地址：" + url);
        }
        connection.setSSLSocketFactory(insecureLakeSslSocketFactory);
        connection.setHostnameVerifier((hostname, session) -> true);
        connection.setConnectTimeout(toMillis(properties.connectTimeout()));
        connection.setReadTimeout(toMillis(properties.requestTimeout()));
        connection.setRequestMethod(method);
        if (headers != null) {
            headers.forEach(connection::setRequestProperty);
        }
        try {
            if (body != null) {
                connection.setDoOutput(true);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }

            int statusCode = connection.getResponseCode();
            InputStream responseStream = statusCode >= HttpURLConnection.HTTP_BAD_REQUEST
                ? connection.getErrorStream()
                : connection.getInputStream();
            if (responseStream == null) {
                return new RawResponse(statusCode, new byte[0]);
            }
            try (InputStream input = responseStream) {
                return new RawResponse(statusCode, input.readAllBytes());
            }
        } finally {
            connection.disconnect();
        }
    }

    boolean isInsecureLakeSearchRequest(String url) {
        LawKnowledgeProperties.LakeSearch lake = properties.getLakeSearch();
        if (!lake.isInsecureSkipTlsVerify() || lake.getBaseUrl() == null) {
            return false;
        }
        URI requestUri = URI.create(url);
        URI lakeUri = URI.create(lake.getBaseUrl());
        return "https".equalsIgnoreCase(requestUri.getScheme())
            && sameHost(requestUri.getHost(), lakeUri.getHost())
            && effectivePort(requestUri) == effectivePort(lakeUri)
            && pathStartsWith(requestUri.getPath(), lakeUri.getPath());
    }

    private HttpRequest.Builder requestBuilder(String url, Map<String, String> headers) {
        return requestBuilder(url, headers, properties.requestTimeout());
    }

    private HttpRequest.Builder requestBuilder(
        String url, Map<String, String> headers, Duration requestTimeout) {
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("下游接口请求超时时间必须大于 0");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(requestTimeout);
        if (headers != null) {
            headers.forEach(builder::header);
        }
        return builder;
    }

    private <T> HttpResponse<T> send(
        HttpRequest request, HttpResponse.BodyHandler<T> handler, int attempts) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                log.debug("调用下游接口 method={}, uri={}, attempt={}/{}", request.method(),
                    request.uri(), attempt, attempts);
                HttpResponse<T> response = httpClient.send(request, handler);
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    return response;
                }
                last = new IllegalStateException(
                    "下游接口 HTTP 状态异常：" + response.statusCode() + "，uri=" + request.uri());
            } catch (HttpTimeoutException e) {
                last = new DownstreamTimeoutException(
                    "下游接口调用超时：" + request.uri(), e);
            } catch (IOException e) {
                last = new IllegalStateException(
                    "下游接口调用失败：" + request.uri() + "，" + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("下游接口调用被中断：" + request.uri(), e);
            }
            log.warn("下游接口调用失败，准备重试 method={}, uri={}, attempt={}/{}", request.method(),
                request.uri(), attempt, attempts);
        }
        throw last == null ? new IllegalStateException("下游接口调用失败：" + request.uri()) : last;
    }

    private <T> HttpResponse<T> sendWithHardTimeout(
        HttpRequest request, HttpResponse.BodyHandler<T> handler, Duration timeout) {
        CompletableFuture<HttpResponse<T>> responseFuture = httpClient.sendAsync(request, handler);
        try {
            HttpResponse<T> response =
                responseFuture.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return response;
            }
            throw new IllegalStateException(
                "下游接口 HTTP 状态异常：" + response.statusCode() + "，uri=" + request.uri());
        } catch (TimeoutException e) {
            responseFuture.cancel(true);
            throw new DownstreamTimeoutException(
                "下游接口调用超时：" + request.uri(), e);
        } catch (InterruptedException e) {
            responseFuture.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("下游接口调用被中断：" + request.uri(), e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException timeoutException) {
                throw new DownstreamTimeoutException(
                    "下游接口调用超时：" + request.uri(), timeoutException);
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException(
                "下游接口调用失败：" + request.uri() + "，" + cause.getMessage(), cause);
        }
    }

    private static SSLSocketFactory buildInsecureLakeSslSocketFactory(
        LawKnowledgeProperties properties) {
        if (!properties.getLakeSearch().isInsecureSkipTlsVerify()) {
            return null;
        }
        try {
            TrustManager[] trustAll = new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAll, new SecureRandom());
            return sslContext.getSocketFactory();
        } catch (Exception e) {
            throw new IllegalStateException("初始化 LakeSearch 非安全 TLS 客户端失败", e);
        }
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static boolean pathStartsWith(String requestPath, String basePath) {
        String normalizedBase = basePath == null || basePath.isBlank() ? "/" : basePath;
        while (normalizedBase.length() > 1 && normalizedBase.endsWith("/")) {
            normalizedBase = normalizedBase.substring(0, normalizedBase.length() - 1);
        }
        if ("/".equals(normalizedBase)) {
            return true;
        }
        return requestPath.equals(normalizedBase) || requestPath.startsWith(normalizedBase + "/");
    }

    private static boolean sameHost(String first, String second) {
        return first != null && second != null && first.equalsIgnoreCase(second);
    }

    private static int toMillis(java.time.Duration duration) {
        return Math.toIntExact(Math.min(Integer.MAX_VALUE, duration.toMillis()));
    }

    private record RawResponse(int statusCode, byte[] body) {
    }

    public record DownloadResponse(
        int statusCode, Map<String, List<String>> headers, InputStream body)
        implements AutoCloseable {

        public DownloadResponse {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            body = body == null ? InputStream.nullInputStream() : body;
        }

        @Override
        public void close() throws IOException {
            body.close();
        }
    }

    public static class DownstreamConnectionException extends IllegalStateException {
        public DownstreamConnectionException(String message) {
            super(message);
        }

        public DownstreamConnectionException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static class DownstreamTimeoutException extends IllegalStateException {
        public DownstreamTimeoutException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final class DisconnectingInputStream extends FilterInputStream {
        private final HttpURLConnection connection;

        private DisconnectingInputStream(InputStream input, HttpURLConnection connection) {
            super(input);
            this.connection = connection;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                connection.disconnect();
            }
        }
    }

    private static boolean isRetryableDownloadStatus(int statusCode) {
        return statusCode == 429 || statusCode == 502 || statusCode == 503 || statusCode == 504;
    }

    private static String basic(String username, String password) {
        String value =
            (username == null ? "" : username) + ":" + (password == null ? "" : password);
        return "Basic " + Base64.getEncoder()
            .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String appendQuery(String url, Map<String, ?> query) {
        if (query == null || query.isEmpty()) {
            return url;
        }
        StringBuilder result = new StringBuilder(url).append(url.contains("?") ? '&' : '?');
        boolean first = true;
        for (Map.Entry<String, ?> entry : query.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            if (!first) {
                result.append('&');
            }
            first = false;
            result.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            result.append('=');
            result.append(
                URLEncoder.encode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8));
        }
        return result.toString();
    }
}
