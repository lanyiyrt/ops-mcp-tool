package com.szse.mcpserver.inspection.security;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
/** Authenticated caller assertion, with no conversation or draft state. */
public record InspectionInvocationContext(String subject, String scopeId) {
    public static String digest(String s) { return digest(s.getBytes(StandardCharsets.UTF_8)); }
    public static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}