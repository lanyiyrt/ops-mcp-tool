package com.szse.mcpserver.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;

/**
 * Central configuration for outbound HTTP transport.
 *
 * <p>A single client shares its connection pool, proxy selection, TLS context and executor
 * across all downstream integrations. Per-request timeouts remain on each request because the
 * downstream services have different latency budgets.</p>
 */
@Configuration(proxyBeanMethods = false)
public class OutboundHttpClientConfig {

    @Bean
    public HttpClient outboundHttpClient(LawKnowledgeProperties properties) {
        return HttpClient.newBuilder()
            .connectTimeout(properties.connectTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }
}
