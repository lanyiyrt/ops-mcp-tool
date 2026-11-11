package com.szse.mcpserver.tool;

import java.util.Map;

public interface McpTool {
    // 工具名称（唯一）
    String name();

    // 工具描述（给大模型看）
    String description();

    // 入参 JSON Schema
    Map<String, Object> inputSchema();

    // 执行逻辑
    Object execute(Map<String, Object> args);
}