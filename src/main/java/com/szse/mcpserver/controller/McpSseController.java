package com.szse.mcpserver.controller;

import com.szse.mcpserver.constant.McpProtocol;
import com.szse.mcpserver.tool.McpTool;
import com.szse.mcpserver.tool.ToolRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequiredArgsConstructor
@Slf4j
public class McpSseController {
    private final ToolRegistry registry;

    @PostMapping("/mcp/rpc")
    public Map<String, Object> rpc(@RequestBody Map<String, Object> body) {
        String id = (String) body.get("id");
        String method = (String) body.get("method");
        Map<String, Object> params = (Map<String, Object>) body.get("params");

        try {
            return switch (method) {
                case "initialize" -> init(id);
                case "notifications/initialized" -> emptyResp();
                case "tools/list" -> listToolResp(id);
                case "tools/call" -> callToolResp(id, params);
                default -> errResp(id, "不支持方法");
            };
        } catch (Exception e) {
            return errResp(id, e.getMessage());
        }
    }

    private Map<String, Object> emptyResp() {
        Map<String, Object> r = new HashMap<>();
        r.put("jsonrpc", "2.0");

        r.put("result", Map.of());
        return r;
    }

    // 初始化握手
    private Map<String, Object> init(String id) {
        Map<String, Object> result = new HashMap<>();
        result.put("protocolVersion", McpProtocol.VERSION);
        result.put("serverInfo",
            Map.of("name", McpProtocol.SERVER_NAME, "version", McpProtocol.SERVER_VERSION));
        result.put("capabilities", Map.of("tools", Map.of()));

        Map<String, Object> resp = new HashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        return resp;
    }

    // 返回所有工具
    private Map<String, Object> listToolResp(String id) {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (McpTool t : registry.getAllTools()) {
            tools.add(Map.of(
                "name", t.name(),
                "description", t.description(),
                "inputSchema", t.inputSchema()
            ));
        }

        return Map.of(
            "jsonrpc", "2.0",
            "id", id,
            "result", Map.of("tools", tools)
        );
    }

    // 调用工具
    private Map<String, Object> callToolResp(String id, Map<String, Object> params) {
        String name = (String) params.get("name");
        long startTime = System.currentTimeMillis();
        log.info("MCP start to call tool: {}", name);
        Map<String, Object> args = (Map<String, Object>) params.get("arguments");

        McpTool tool = registry.getTool(name);
        if (tool == null) {
            return errResp(id, "工具不存在");
        }

        Object data = tool.execute(args);
        Map<String, Object> result = Map.of(
            "jsonrpc", "2.0",
            "id", id,
            "result", Map.of(
                "content", List.of(Map.of("type", "text", "text", data)),
                "isError", false
            )
        );
        log.info("MCP end to call tool: {}, cost is {} ms", name,
            System.currentTimeMillis() - startTime);
        return result;
    }

    private Map<String, Object> errResp(String id, String msg) {
        return Map.of(
            "jsonrpc", "2.0",
            "id", id,
            "error", Map.of("message", msg)
        );
    }
}
