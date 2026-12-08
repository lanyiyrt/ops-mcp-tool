package com.szse.mcpserver.inspection.model;

import java.util.Map;
import java.util.List;
import org.slf4j.MDC;

public record InspectionResult(boolean ok, String code, String message,
                               String trace_id, Map<String, Object> data, List<Object> source_refs) {
    public static InspectionResult of(String code, String message, Map<String, Object> data) {
        boolean success = java.util.Set.of("OK", "MATCHED", "AMBIGUOUS", "ALREADY_SUBMITTED").contains(code);
        return new InspectionResult(success, code, message, MDC.get("traceId"), data, List.of());
    }
    public static InspectionResult of(String code, String message) { return of(code, message, Map.of()); }
}
