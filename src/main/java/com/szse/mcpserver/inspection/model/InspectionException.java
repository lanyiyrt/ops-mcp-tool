package com.szse.mcpserver.inspection.model;

public class InspectionException extends RuntimeException {
    private final String code;
    public InspectionException(String code, String message) { super(message); this.code = code; }
    public String code() { return code; }
}
