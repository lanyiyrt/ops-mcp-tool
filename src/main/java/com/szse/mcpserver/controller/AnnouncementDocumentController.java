package com.szse.mcpserver.controller;

import com.szse.mcpserver.law.gateway.LawHttpClient;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/announcement-documents")
@RequiredArgsConstructor
@Slf4j
public class AnnouncementDocumentController {
    private static final Set<String> SUPPORTED_SCHEMES = Set.of("http", "https");
    private static final String FALLBACK_FILE_NAME = "announcement-document";

    private final LawHttpClient http;

    @GetMapping("/download")
    public void download(
        @RequestParam String url,
        @RequestHeader(name = HttpHeaders.RANGE, required = false) String range,
        @RequestHeader(name = HttpHeaders.IF_RANGE, required = false) String ifRange,
        HttpServletResponse response) throws IOException {
        String sourceUrl = validateSourceUrl(url);
        String sourceHost = URI.create(sourceUrl).getHost();
        long startedNanos = System.nanoTime();
        Map<String, String> forwardedHeaders =
            DocumentDownloadSupport.requestHeaders(range, ifRange);
        try (LawHttpClient.DownloadResponse download =
                 http.getStream(sourceUrl, forwardedHeaders)) {
            response.setStatus(download.statusCode());
            DocumentDownloadSupport.copyResponseHeaders(download.headers(), response);
            DocumentDownloadSupport.applyFallbackHeaders(
                FALLBACK_FILE_NAME, download.statusCode(), response);

            long bytes;
            try {
                bytes = DocumentDownloadSupport.copy(download.body(), response.getOutputStream());
                response.flushBuffer();
            } catch (IOException e) {
                log.warn("公告文档下载流传输中断，host={}, durationMs={}, error={}", sourceHost,
                    DocumentDownloadSupport.elapsedMillis(startedNanos), e.getMessage());
                throw e;
            }
            log.info("公告文档下载完成，host={}, status={}, bytes={}, durationMs={}", sourceHost,
                download.statusCode(), bytes,
                DocumentDownloadSupport.elapsedMillis(startedNanos));
        }
    }

    private static String validateSourceUrl(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("公告文档 URL 不能为空");
        }
        URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("公告文档 URL 必须是合法的 HTTP/HTTPS 地址", e);
        }
        String scheme = uri.getScheme();
        if (!uri.isAbsolute() || scheme == null
            || !SUPPORTED_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))
            || uri.getHost() == null || uri.getHost().isBlank()
            || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("公告文档 URL 必须是合法的 HTTP/HTTPS 地址");
        }
        return uri.toASCIIString();
    }
}
