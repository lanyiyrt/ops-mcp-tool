package com.szse.mcpserver.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

@Data
@Component
@ConfigurationProperties(prefix = "mcp.tools")
public class McpToolsProperties {
    private boolean previewEnabled;
    private Set<String> disabledTools = new LinkedHashSet<>();
}
