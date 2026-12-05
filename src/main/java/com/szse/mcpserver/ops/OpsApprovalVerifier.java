package com.szse.mcpserver.ops;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class OpsApprovalVerifier {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json;
    private final String url;
    private final String key;

    public OpsApprovalVerifier(ObjectMapper json,
            @Value("${ops.approval.verification-url:}") String url,
            @Value("${ops.approval.verification-key:}") String key) {
        this.json = json;
        this.url = url;
        this.key = key;
    }

    boolean permits(UUID approval, String service, List<String> nodes) throws IOException, InterruptedException {
        if (url.isBlank() || key.isBlank()) return false;
        var payload = json.writeValueAsString(Map.of("approvalId", approval, "service", service, "nodes", nodes));
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("X-Ops-Approval-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 204;
    }
}
