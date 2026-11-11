package com.szse.mcpserver.controller;

import com.szse.mcpserver.config.TraceIdFilter;
import com.szse.mcpserver.law.gateway.LakeSearchGateway;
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
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyMap;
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
class RegulatoryDocumentControllerTest {
    @Mock LakeSearchGateway lakeSearchGateway;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = standaloneSetup(new RegulatoryDocumentController(lakeSearchGateway))
            .setControllerAdvice(new RegulatoryDocumentExceptionHandler())
            .addFilter(new TraceIdFilter())
            .build();
    }

    @Test
    void streamsBinaryBodyAndOnlySafeResponseHeaders() throws Exception {
        byte[] binary = new byte[]{0, 1, 2, 127, (byte) 128, (byte) 255};
        when(lakeSearchGateway.openDocumentDownload(eq("file-1"), argThat(headers ->
            "bytes=0-3".equals(headers.get(HttpHeaders.RANGE))
                && "etag-1".equals(headers.get(HttpHeaders.IF_RANGE))
                && "trace-123".equals(headers.get(TraceIdFilter.TRACE_ID_HEADER))
                && !headers.containsKey(HttpHeaders.AUTHORIZATION))))
            .thenReturn(new LakeSearchGateway.DocumentDownload(206, Map.of(
                HttpHeaders.CONTENT_TYPE, List.of("application/pdf"),
                HttpHeaders.CONTENT_DISPOSITION,
                List.of("attachment; filename=regulation.pdf"),
                HttpHeaders.CONTENT_LENGTH, List.of(String.valueOf(binary.length)),
                HttpHeaders.CONTENT_RANGE, List.of("bytes 0-5/6"),
                HttpHeaders.SET_COOKIE, List.of("JSESSIONID=downstream")),
                new ByteArrayInputStream(binary)));

        mockMvc.perform(get("/api/v1/regulatory-documents/file-1/download")
                .header(HttpHeaders.RANGE, "bytes=0-3")
                .header(HttpHeaders.IF_RANGE, "etag-1")
                .header(TraceIdFilter.TRACE_ID_HEADER, "trace-123"))
            .andExpect(status().isPartialContent())
            .andExpect(content().bytes(binary))
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=regulation.pdf"))
            .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 0-5/6"))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
            .andExpect(header().string(TraceIdFilter.TRACE_ID_HEADER, "trace-123"));

        verify(lakeSearchGateway).openDocumentDownload(eq("file-1"), argThat(headers ->
            !headers.containsKey(HttpHeaders.AUTHORIZATION)));
    }

    @Test
    void passesDownstreamErrorStatusAndBodyThrough() throws Exception {
        byte[] errorBody = "{\"error_code\":\"KOS.00050001\"}"
            .getBytes(StandardCharsets.UTF_8);
        when(lakeSearchGateway.openDocumentDownload(eq("missing-file"), anyMap()))
            .thenReturn(new LakeSearchGateway.DocumentDownload(500,
                Map.of(HttpHeaders.CONTENT_TYPE, List.of("application/json")),
                new ByteArrayInputStream(errorBody)));

        mockMvc.perform(get("/api/v1/regulatory-documents/missing-file/download"))
            .andExpect(status().isInternalServerError())
            .andExpect(content().bytes(errorBody))
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/json"))
            .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));
    }

    @Test
    void mapsInvalidFileIdToBadRequestWithTraceId() throws Exception {
        when(lakeSearchGateway.openDocumentDownload(eq("bad-id"), anyMap()))
            .thenThrow(new IllegalArgumentException("待下载的文档 ID 格式不合法"));

        mockMvc.perform(get("/api/v1/regulatory-documents/bad-id/download")
                .header(TraceIdFilter.TRACE_ID_HEADER, "trace-invalid"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_FILE_ID"))
            .andExpect(jsonPath("$.traceId").value("trace-invalid"));
    }

    @Test
    void mapsLakeSearchTimeoutToGatewayTimeout() throws Exception {
        when(lakeSearchGateway.openDocumentDownload(eq("file-timeout"), anyMap()))
            .thenThrow(new DownstreamTimeoutException("timeout", new SocketTimeoutException()));

        mockMvc.perform(get("/api/v1/regulatory-documents/file-timeout/download"))
            .andExpect(status().isGatewayTimeout())
            .andExpect(jsonPath("$.code").value("LAKE_SEARCH_TIMEOUT"));
    }
}
