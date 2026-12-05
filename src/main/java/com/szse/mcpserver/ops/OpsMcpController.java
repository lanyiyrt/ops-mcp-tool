package com.szse.mcpserver.ops;

import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
public class OpsMcpController {
    public static final String RESTART = "restart_service";
    public static final String STATUS = "service_status";
    private static final String SERVICE = "[a-z][a-z0-9_-]{0,30}";
    private static final String OCTET = "(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])";
    private static final String NODE = OCTET + "(?:\\." + OCTET + "){3}";

    private final ObjectMapper json = new ObjectMapper();
    private final OpsSshService ssh;
    private final OpsApprovalVerifier approvals;
    private final String token;

    public OpsMcpController(OpsSshService ssh, OpsApprovalVerifier approvals,
                            @Value("${ops.mcp.token:}") String token) {
        this.ssh = ssh;
        this.approvals = approvals;
        this.token = token;
    }

    @PostMapping(path = "/mcp/ops", produces = "application/json")
    public ResponseEntity<?> rpc(@RequestHeader(value = "Authorization", defaultValue = "") String authorization,
                                 @RequestBody Map<String, Object> body) {
        if (token.isBlank() || !MessageDigest.isEqual(authorization.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + token).getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Object id = body.get("id");
        String method = Objects.toString(body.get("method"), "");
        if ("notifications/initialized".equals(method)) return ResponseEntity.accepted().build();
        if (!(id instanceof Number || id instanceof String) || !"2.0".equals(body.get("jsonrpc"))) {
            return ResponseEntity.badRequest().build();
        }
        try {
            Object result = switch (method) {
                case "initialize" -> Map.of("protocolVersion", "2025-11-25",
                        "capabilities", Map.of("tools", Map.of()),
                        "serverInfo", Map.of("name", "ops-mcp", "version", "1.0.0"));
                case "tools/list" -> Map.of("tools", List.of(
                        definition(RESTART, "Run stopapp && startapp for one service on the approved nodes.", true),
                        definition(STATUS, "Run the status alias for one service on the selected nodes.", false)));
                case "tools/call" -> call(body.get("params"));
                case "ping" -> Map.of();
                default -> null;
            };
            if (result == null) return error(id, -32601, "Unsupported MCP method");
            return ResponseEntity.ok(Map.of("jsonrpc", "2.0", "id", id, "result", result));
        } catch (IllegalArgumentException e) {
            return error(id, -32602, "Invalid operation arguments");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error(id, -32603, "Operation result unavailable");
        } catch (Exception e) {
            return error(id, -32603, "Operation result unavailable");
        }
    }

    private Object call(Object rawParams) throws Exception {
        if (!(rawParams instanceof Map<?, ?> params) || !(params.get("arguments") instanceof Map<?, ?> args)) {
            throw new IllegalArgumentException();
        }
        boolean restart = RESTART.equals(params.get("name"));
        if (!restart && !STATUS.equals(params.get("name"))) throw new IllegalArgumentException();
        if (!(args.get("service") instanceof String service) || !service.matches(SERVICE)
                || !(args.get("nodes") instanceof List<?> rawNodes) || rawNodes.isEmpty() || rawNodes.size() > 16
                || rawNodes.stream().anyMatch(node -> !(node instanceof String s) || !s.matches(NODE))
                || new HashSet<>(rawNodes).size() != rawNodes.size()) {
            throw new IllegalArgumentException();
        }
        List<String> nodes = rawNodes.stream().map(String.class::cast).toList();
        UUID approval = restart ? UUID.fromString(Objects.toString(args.get("approval_id"), "")) : null;
        if (restart && !approvals.permits(approval, service, nodes)) {
            return Map.of("isError", true, "content", List.of(Map.of("type", "text", "text",
                    "Restart denied: approval is missing, inactive, or does not cover the requested nodes.")));
        }
        var data = Map.of("service", service, "nodes", ssh.run(service, nodes, approval, restart));
        return Map.of("structuredContent", data, "isError", false,
                "content", List.of(Map.of("type", "text", "text", json.writeValueAsString(data))));
    }

    private Map<String, Object> definition(String name, String description, boolean restart) {
        var properties = new java.util.LinkedHashMap<String, Object>();
        properties.put("service", Map.of("type", "string", "pattern", "^" + SERVICE + "$"));
        properties.put("nodes", Map.of("type", "array", "minItems", 1, "maxItems", 16, "uniqueItems", true,
                "items", Map.of("type", "string", "pattern", "^" + NODE + "$")));
        if (restart) properties.put("approval_id", Map.of("type", "string", "format", "uuid"));
        return Map.of("name", name, "description", description, "inputSchema", Map.of("type", "object",
                "properties", properties, "required", List.copyOf(properties.keySet()), "additionalProperties", false));
    }

    private ResponseEntity<?> error(Object id, int code, String message) {
        return ResponseEntity.ok(Map.of("jsonrpc", "2.0", "id", id, "error", Map.of("code", code, "message", message)));
    }
}

