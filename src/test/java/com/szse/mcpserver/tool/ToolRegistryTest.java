package com.szse.mcpserver.tool;

import com.szse.mcpserver.config.McpToolsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolRegistryTest {

    @Test
    void bindsCommaSeparatedDisabledToolNames() {
        MapConfigurationPropertySource source = new MapConfigurationPropertySource(Map.of(
            "mcp.tools.disabled-tools", "search_legal_basis,query_journal_knowledge_library"));

        McpToolsProperties properties = new Binder(source)
            .bind("mcp.tools", Bindable.of(McpToolsProperties.class))
            .get();

        assertThat(properties.getDisabledTools()).containsExactly(
            "search_legal_basis", "query_journal_knowledge_library");
    }

    @Test
    void excludesConfiguredToolsFromListAndLookup() {
        McpTool enabledTool = tool("enabled_tool");
        McpTool disabledTool = tool("disabled_tool");
        ApplicationContext context = mock(ApplicationContext.class);
        when(context.getBeansOfType(McpTool.class)).thenReturn(Map.of(
            "enabledTool", enabledTool,
            "disabledTool", disabledTool));
        McpToolsProperties properties = new McpToolsProperties();
        properties.setDisabledTools(Set.of(" disabled_tool "));

        ToolRegistry registry = new ToolRegistry(context, properties);
        registry.init();

        assertThat(registry.getAllTools()).extracting(McpTool::name)
            .containsExactly("enabled_tool");
        assertThat(registry.getTool("enabled_tool")).isSameAs(enabledTool);
        assertThat(registry.getTool("disabled_tool")).isNull();
    }

    private McpTool tool(String name) {
        McpTool tool = mock(McpTool.class);
        when(tool.name()).thenReturn(name);
        when(tool.inputSchema()).thenReturn(Map.of());
        when(tool.execute(Map.of())).thenReturn(List.of());
        return tool;
    }
}
