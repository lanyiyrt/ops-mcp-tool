package com.szse.mcpserver;

import com.szse.mcpserver.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class McpserverApplicationTests {
    @Autowired
    private ToolRegistry toolRegistry;

    @Test
    void contextLoads() {
        assertThat(toolRegistry.getTool("query_journal_knowledge_library")).isNotNull();
        assertThat(toolRegistry.getTool("search_enterprise_administrative_penalty_cases")).isNull();
        assertThat(toolRegistry.getTool("search_enterprise_disciplinary_action_cases")).isNull();
        assertThat(toolRegistry.getTool("search_legal_basis")).isNull();
    }

}
