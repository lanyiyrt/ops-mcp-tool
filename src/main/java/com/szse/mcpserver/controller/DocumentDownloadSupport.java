package com.szse.mcpserver.controller;

import com.szse.mcpserver.config.TraceIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class DocumentDownloadSupport {
    private static final int BUFFER_SIZE = 16 * 1024;
    private static final Set<String> FORWARDED_RESPONSE_HEADERS = Set.of(
        HttpHeaders.CONTENT_TYPE.toLowerCase(Locale.ROOT),
        HttpHeaders.CONTENT_DISPOSITION.toLowerCase(Locale.ROOT),
        HttpHeaders.CONTENT_LENGTH.toLowerCase(Locale.ROOT),
        HttpHeaders.ETAG.toLowerCase(Locale.ROOT),
        HttpHeaders.LAST_MODIFIED.toLowerCase(Locale.ROOT),
        HttpHeaders.ACCEPT_RANGES.toLowerCase(Locale.ROOT),
        HttpHeaders.CONTENT_RANGE.toLowerCase(Locale.ROOT),
        HttpHeaders.CACHE_CONTROL.toLowerCase(Locale.ROOT));

    private DocumentDownloadSupport() {
    }

    static Map<String, String> requestHeaders(String range, String ifRange) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (range != null && !range.isBlank()) {
            headers.put(HttpHeaders.RANGE, range);
        }
        if (ifRange != null && !ifRange.isBlank()) {
            headers.put(HttpHeaders.IF_RANGE, ifRange);
        }
        String traceId = MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY);
        if (traceId != null && !traceId.isBlank()) {
            headers.put(TraceIdFilter.TRACE_ID_HEADER, traceId);
        }
        return headers;
    }

    static void copyResponseHeaders(
        Map<String, List<String>> downstreamHeaders, HttpServletResponse response) {
        downstreamHeaders.forEach((name, values) -> {
            if (name == null
                || !FORWARDED_RESPONSE_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                return;
            }
            values.stream().filter(value -> value != null && !value.isBlank())
                .forEach(value -> response.addHeader(name, value));
        });
    }

    static void applyFallbackHeaders(
        String fallbackFileName, int statusCode, HttpServletResponse response) {
        if ((statusCode == HttpServletResponse.SC_OK
            || statusCode == HttpServletResponse.SC_PARTIAL_CONTENT)
            && !response.containsHeader(HttpHeaders.CONTENT_TYPE)) {
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        }
        if ((statusCode == HttpServletResponse.SC_OK
            || statusCode == HttpServletResponse.SC_PARTIAL_CONTENT)
            && !response.containsHeader(HttpHeaders.CONTENT_DISPOSITION)) {
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment()
                    .filename(fallbackFileName, StandardCharsets.UTF_8)
                    .build().toString());
        }
        if (!response.containsHeader(HttpHeaders.CACHE_CONTROL)) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        }
    }

    static long copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) >= 0) {
            if (read == 0) {
                continue;
            }
            output.write(buffer, 0, read);
            total += read;
        }
        return total;
    }

    static long elapsedMillis(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }
}
