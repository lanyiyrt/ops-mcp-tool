package com.szse.mcpserver.controller;

import com.szse.mcpserver.config.TraceIdFilter;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.law.gateway.LawHttpClient.DownstreamTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

@ExtendWith(MockitoExtension.class)
class AnnouncementDocumentControllerTest {
    @Mock LawHttpClient http;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = standaloneSetup(new AnnouncementDocumentController(http))
            .setControllerAdvice(new AnnouncementDocumentExceptionHandler())
            .addFilter(new TraceIdFilter())
            .build();
    }

    @Test
    void streamsAnnouncementFromHttpUrl() throws Exception {
        String sourceUrl = "http://files.example.com/notices/announcement.pdf?token=a&part=1";
        byte[] binary = new byte[]{0, 1, 2, (byte) 255};
        when(http.getStream(eq(sourceUrl), argThat(headers ->
            "bytes=0-3".equals(headers.get(HttpHeaders.RANGE))
                && "etag-1".equals(headers.get(HttpHeaders.IF_RANGE))
                && "trace-123".equals(headers.get(TraceIdFilter.TRACE_ID_HEADER)))))
            .thenReturn(new LawHttpClient.DownloadResponse(206, Map.of(
                HttpHeaders.CONTENT_TYPE, List.of("application/pdf"),
                HttpHeaders.CONTENT_DISPOSITION,
                List.of("attachment; filename=announcement.pdf"),
                HttpHeaders.CONTENT_RANGE, List.of("bytes 0-3/4"),
                HttpHeaders.SET_COOKIE, List.of("SESSION=downstream")),
                new ByteArrayInputStream(binary)));

        mockMvc.perform(get("/api/v1/announcement-documents/download")
                .param("url", sourceUrl)
                .header(HttpHeaders.RANGE, "bytes=0-3")
                .header(HttpHeaders.IF_RANGE, "etag-1")
                .header(TraceIdFilter.TRACE_ID_HEADER, "trace-123"))
            .andExpect(status().isPartialContent())
            .andExpect(content().bytes(binary))
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=announcement.pdf"))
            .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 0-3/4"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andExpect(header().string(TraceIdFilter.TRACE_ID_HEADER, "trace-123"));

        verify(http).getStream(eq(sourceUrl), argThat(headers ->
            !headers.containsKey(HttpHeaders.AUTHORIZATION)));
    }

    @Test
    void addsGenericDownloadHeadersWhenDownstreamOmitsThem() throws Exception {
        String sourceUrl = "https://files.example.com/announcement";
        when(http.getStream(eq(sourceUrl), argThat(headers ->
            !headers.containsKey(HttpHeaders.RANGE)
                && !headers.containsKey(HttpHeaders.IF_RANGE))))
            .thenReturn(new LawHttpClient.DownloadResponse(200, Map.of(),
                new ByteArrayInputStream("announcement".getBytes())));

        mockMvc.perform(get("/api/v1/announcement-documents/download")
                .param("url", sourceUrl))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE,
                "application/octet-stream"))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"announcement-document\"; "
                    + "filename*=UTF-8''announcement-document"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private, no-store"));
    }

    @Test
    void rejectsNonHttpUrl() throws Exception {
        mockMvc.perform(get("/api/v1/announcement-documents/download")
                .param("url", "file:///etc/passwd")
                .header(TraceIdFilter.TRACE_ID_HEADER, "trace-invalid"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_ANNOUNCEMENT_URL"))
            .andExpect(jsonPath("$.traceId").value("trace-invalid"));
    }

    @Test
    void mapsDownstreamTimeoutToGatewayTimeout() throws Exception {
        String sourceUrl = "http://files.example.com/timeout.pdf";
        when(http.getStream(eq(sourceUrl), argThat(headers ->
            !headers.containsKey(HttpHeaders.RANGE)
                && !headers.containsKey(HttpHeaders.IF_RANGE))))
            .thenThrow(new DownstreamTimeoutException("timeout", new SocketTimeoutException()));

        mockMvc.perform(get("/api/v1/announcement-documents/download")
                .param("url", sourceUrl))
            .andExpect(status().isGatewayTimeout())
            .andExpect(jsonPath("$.code").value("ANNOUNCEMENT_DOWNLOAD_TIMEOUT"));
    }
}
