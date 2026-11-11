package com.szse.mcpserver.controller;

import com.szse.mcpserver.config.TraceIdFilter;
import com.szse.mcpserver.law.gateway.LawHttpClient.DownstreamConnectionException;
import com.szse.mcpserver.law.gateway.LawHttpClient.DownstreamTimeoutException;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = AnnouncementDocumentController.class)
public class AnnouncementDocumentExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> invalidUrl(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(
            error("INVALID_ANNOUNCEMENT_URL", exception.getMessage()));
    }

    @ExceptionHandler(DownstreamTimeoutException.class)
    public ResponseEntity<ApiError> downstreamTimeout() {
        return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(
            error("ANNOUNCEMENT_DOWNLOAD_TIMEOUT", "公告文档下载超时"));
    }

    @ExceptionHandler(DownstreamConnectionException.class)
    public ResponseEntity<ApiError> downstreamUnavailable() {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(
            error("ANNOUNCEMENT_DOWNLOAD_UNAVAILABLE", "公告文档下载服务暂时不可用"));
    }

    private static ApiError error(String code, String message) {
        return new ApiError(code, message, MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY));
    }

    public record ApiError(String code, String message, String traceId) {
    }
}
