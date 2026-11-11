package com.szse.mcpserver.controller;

import com.szse.mcpserver.config.TraceIdFilter;
import com.szse.mcpserver.law.gateway.LawHttpClient.DownstreamConnectionException;
import com.szse.mcpserver.law.gateway.LawHttpClient.DownstreamTimeoutException;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = RegulatoryDocumentController.class)
public class RegulatoryDocumentExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> invalidFileId(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(
            error("INVALID_FILE_ID", exception.getMessage()));
    }

    @ExceptionHandler(DownstreamTimeoutException.class)
    public ResponseEntity<ApiError> downstreamTimeout() {
        return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(
            error("LAKE_SEARCH_TIMEOUT", "LakeSearch 文档下载超时"));
    }

    @ExceptionHandler(DownstreamConnectionException.class)
    public ResponseEntity<ApiError> downstreamUnavailable() {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(
            error("LAKE_SEARCH_UNAVAILABLE", "LakeSearch 文档下载服务暂时不可用"));
    }

    private static ApiError error(String code, String message) {
        return new ApiError(code, message, MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY));
    }

    public record ApiError(String code, String message, String traceId) {
    }
}
