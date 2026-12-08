package com.szse.mcpserver.inspection.mock;

import com.szse.mcpserver.inspection.config.*;
import com.szse.mcpserver.inspection.controller.InspectionMcpController;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.szse.mcpserver.inspection.repository.JdbcInspectionStore;
import com.szse.mcpserver.inspection.security.InspectionIdentityVerifier;
import com.szse.mcpserver.inspection.service.*;
import com.szse.mcpserver.config.TraceIdFilter;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/** Standalone mock: never loads the existing application's credential-bearing application.yaml. */
public class InspectionMockLauncher {
    public static void main(String[] args) {
        SpringApplication app=new SpringApplication(MockConfiguration.class);
        app.setAdditionalProfiles("inspection-standalone-mock");
        app.setDefaultProperties(Map.of("spring.config.name","inspection-mock",
                "server.address","127.0.0.1","server.port","18090","inspection.enabled","true","inspection.mode","MOCK"));
        app.addListeners(event -> {
            if (event instanceof ApplicationEnvironmentPreparedEvent prepared
                    && !"MOCK".equals(prepared.getEnvironment().getProperty("inspection.mode","MOCK"))) {
                throw new IllegalStateException("The standalone mock launcher cannot enable LIVE mode");
            }
            if(event instanceof ApplicationEnvironmentPreparedEvent prepared
                    && prepared.getEnvironment().getProperty("inspection.api-version")==null
                    && prepared.getEnvironment().getProperty("inspection.jdbc-url","").contains("inspection-mock-v2/")) {
                // Old local V2 configuration predates api-version. Never open its data with the V3 schema.
                prepared.getEnvironment().getPropertySources().addFirst(new MapPropertySource("legacy-inspection-v2",Map.of("inspection.api-version","2")));
            }
        });
        app.run(args);
    }
    @Configuration(proxyBeanMethods=false)
    @Profile("inspection-standalone-mock")
    @EnableAutoConfiguration
    @Import({InspectionProperties.class,InspectionDataSourceConfiguration.class,JdbcInspectionStore.class,
            InspectionIdentityVerifier.class,
            InspectionToolRegistry.class,InspectionMcpController.class,TraceIdFilter.class})
    public static class MockConfiguration {
        @Bean ObjectMapper inspectionJsonMapper() { return new ObjectMapper(); }
        @Bean HttpClient inspectionHttpClient() { return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(); }
    }
}
