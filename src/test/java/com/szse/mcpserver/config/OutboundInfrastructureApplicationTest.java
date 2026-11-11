package com.szse.mcpserver.config;

import com.szse.mcpserver.law.gateway.LakeSearchGateway;
import com.szse.mcpserver.law.gateway.LawHttpClient;
import com.szse.mcpserver.service.CninfoAnnouncementClient;
import com.szse.mcpserver.service.EnterpriseProfileCaseClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class OutboundInfrastructureApplicationTest {
    @Autowired HttpClient httpClient;
    @Autowired ObjectMapper objectMapper;
    @Autowired LawHttpClient lawHttpClient;
    @Autowired CninfoAnnouncementClient cninfoClient;
    @Autowired EnterpriseProfileCaseClient enterpriseProfileClient;
    @Autowired LakeSearchGateway lakeSearchGateway;

    @Test
    void downstreamClientsShareHttpTransportAndJsonMapper() {
        assertThat(ReflectionTestUtils.getField(lawHttpClient, "httpClient"))
            .isSameAs(httpClient);
        assertThat(ReflectionTestUtils.getField(cninfoClient, "httpClient"))
            .isSameAs(httpClient);
        assertThat(ReflectionTestUtils.getField(enterpriseProfileClient, "httpClient"))
            .isSameAs(httpClient);

        assertThat(ReflectionTestUtils.getField(lawHttpClient, "objectMapper"))
            .isSameAs(objectMapper);
        assertThat(ReflectionTestUtils.getField(cninfoClient, "objectMapper"))
            .isSameAs(objectMapper);
        assertThat(ReflectionTestUtils.getField(enterpriseProfileClient, "objectMapper"))
            .isSameAs(objectMapper);
        assertThat(ReflectionTestUtils.getField(lakeSearchGateway, "objectMapper"))
            .isSameAs(objectMapper);
    }
}
