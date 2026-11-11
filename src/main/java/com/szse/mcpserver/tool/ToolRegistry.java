package com.szse.mcpserver.tool;

import com.szse.mcpserver.config.McpToolsProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class ToolRegistry {
    private final ApplicationContext ctx;
    private final McpToolsProperties properties;
    private final Map<String, McpTool> toolMap = new HashMap<>();

    @PostConstruct
    public void init() {
        Set<String> disabledTools = properties.getDisabledTools().stream()
            .filter(name -> name != null && !name.isBlank())
            .map(String::trim)
            .collect(Collectors.toSet());
        Map<String, McpTool> beans = ctx.getBeansOfType(McpTool.class);
        for (McpTool tool : beans.values()) {
            if (!disabledTools.contains(tool.name())) {
                toolMap.put(tool.name(), tool);
            }
        }
    }

    public List<McpTool> getAllTools() {
        return new ArrayList<>(toolMap.values());
    }

    public McpTool getTool(String name) {
        return toolMap.get(name);
    }
}
