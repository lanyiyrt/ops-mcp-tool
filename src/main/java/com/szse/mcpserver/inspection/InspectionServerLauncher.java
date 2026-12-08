package com.szse.mcpserver.inspection;

import com.szse.mcpserver.config.TraceIdFilter;
import com.szse.mcpserver.inspection.config.*;
import com.szse.mcpserver.inspection.controller.InspectionMcpController;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.szse.mcpserver.inspection.repository.JdbcInspectionStore;
import com.szse.mcpserver.inspection.security.InspectionIdentityVerifier;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;

/** Deployable inspection-only entry point. External inspection config replaces application.yaml. */
public final class InspectionServerLauncher {
    private InspectionServerLauncher(){}
    public static void main(String[] args) {
        var application=new SpringApplication(ServerConfiguration.class);
        application.setDefaultProperties(Map.of("spring.config.name","inspection-service","server.address","127.0.0.1","server.port","18090","inspection.enabled","true","inspection.api-version","4","inspection.mode","MOCK"));
        application.addListeners(event->{if(event instanceof ApplicationEnvironmentPreparedEvent ready)validate(ready.getEnvironment());});
        application.run(args);
    }
    static void validate(Environment environment) {
        if(!"4".equals(environment.getProperty("inspection.api-version","4")))throw new IllegalStateException("Standalone inspection deployment requires business contract 4");
        if(!Set.of("MOCK","LIVE").contains(environment.getProperty("inspection.mode","MOCK")))throw new IllegalStateException("Configure inspection.mode as MOCK or LIVE");
        if(environment.getProperty("inspection.service-token","").isBlank())throw new IllegalStateException("Configure inspection.service-token using external configuration");
    }
    @Configuration(proxyBeanMethods=false)
    @EnableAutoConfiguration
    @Import({InspectionProperties.class,InspectionDataSourceConfiguration.class,JdbcInspectionStore.class,InspectionIdentityVerifier.class,InspectionToolRegistry.class,InspectionMcpController.class,TraceIdFilter.class})
    public static class ServerConfiguration {
        @Bean ObjectMapper inspectionJsonMapper(){return new ObjectMapper();}
        @Bean HttpClient inspectionHttpClient(){return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();}
    }
}
