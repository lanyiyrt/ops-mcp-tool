package com.szse.mcpserver.controller;

import com.szse.mcpserver.law.gateway.LakeSearchGateway;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/regulatory-documents")
@RequiredArgsConstructor
@Slf4j
public class RegulatoryDocumentController {
    private final LakeSearchGateway lakeSearchGateway;

    @GetMapping("/{fileId}/download")
    public void download(
        @PathVariable String fileId,
        @RequestHeader(name = HttpHeaders.RANGE, required = false) String range,
        @RequestHeader(name = HttpHeaders.IF_RANGE, required = false) String ifRange,
        HttpServletResponse response) throws IOException {
        long startedNanos = System.nanoTime();
        Map<String, String> forwardedHeaders =
            DocumentDownloadSupport.requestHeaders(range, ifRange);
        try (LakeSearchGateway.DocumentDownload download =
                 lakeSearchGateway.openDocumentDownload(fileId, forwardedHeaders)) {
            response.setStatus(download.statusCode());
            DocumentDownloadSupport.copyResponseHeaders(download.headers(), response);
            DocumentDownloadSupport.applyFallbackHeaders(
                "document-" + fileId, download.statusCode(), response);

            long bytes;
            try {
                bytes = DocumentDownloadSupport.copy(
                    download.body(), response.getOutputStream());
                response.flushBuffer();
            } catch (IOException e) {
                log.warn("法规文档下载流传输中断，fileId={}, durationMs={}, error={}", fileId,
                    DocumentDownloadSupport.elapsedMillis(startedNanos), e.getMessage());
                throw e;
            }
            log.info("法规文档下载完成，fileId={}, status={}, bytes={}, durationMs={}", fileId,
                download.statusCode(), bytes,
                DocumentDownloadSupport.elapsedMillis(startedNanos));
        }
    }
}
