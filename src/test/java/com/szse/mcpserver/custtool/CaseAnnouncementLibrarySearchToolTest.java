package com.szse.mcpserver.custtool;

import com.szse.mcpserver.config.CninfoProperties;
import com.szse.mcpserver.service.CninfoAnnouncementClient;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CaseAnnouncementLibrarySearchToolTest {

    @Test
    void usesConfiguredDefaultTopKWhenRequestOmitsIt() {
        CninfoAnnouncementClient announcementClient = mock(CninfoAnnouncementClient.class);
        CninfoProperties properties = new CninfoProperties();
        properties.setDefaultTopK(37);
        CaseAnnouncementLibrarySearchTool tool =
            new CaseAnnouncementLibrarySearchTool(announcementClient, properties);
        when(announcementClient.searchRegulatoryLetters(anyMap())).thenReturn("[]");

        Object result = tool.execute(Map.of("question", "监管函"));

        assertThat(result).isEqualTo("[]");
        verify(announcementClient).searchRegulatoryLetters(
            Map.of("question", "监管函", "topK", 37));
    }
}
