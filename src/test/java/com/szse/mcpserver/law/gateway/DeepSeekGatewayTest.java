package com.szse.mcpserver.law.gateway;

import com.szse.mcpserver.config.LegalBasisSearchProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class DeepSeekGatewayTest {
    @Test
    @SuppressWarnings("unchecked")
    void callsOfficialApiWithV4ProAndFlashModels(CapturedOutput output) {
        LawHttpClient http = mock(LawHttpClient.class);
        LegalBasisSearchProperties properties = new LegalBasisSearchProperties();
        properties.getPlanner().setApiKey("official-key");
        properties.getPlanner().setTemperature(0.0);
        properties.getPlanner().setTopP(1.0);
        properties.getExtractor().setApiKey("official-key");
        properties.getExtractor().setTemperature(0.25);
        properties.getExtractor().setTopP(0.75);
        when(http.objectMapper()).thenReturn(JsonMapper.builder().build());
        when(http.postOnce(eq("https://api.deepseek.com/chat/completions"), any(), any()))
            .thenReturn(response("content"));
        when(http.postOnce(eq("https://api.deepseek.com/chat/completions"), any(), any(),
            eq(Duration.ofMinutes(1)))).thenReturn(response("content"));
        DeepSeekGateway gateway = new DeepSeekGateway(http, properties);

        assertThat(gateway.plan("prompt")).isEqualTo("content");
        assertThat(gateway.extract("prompt")).isEqualTo("content");
        ArgumentCaptor<Map<String, Object>> bodyCaptor =
            ArgumentCaptor.forClass((Class<Map<String, Object>>) (Class<?>) Map.class);
        verify(http).postOnce(
            eq("https://api.deepseek.com/chat/completions"), bodyCaptor.capture(),
            eq(Map.of("Content-Type", "application/json",
                "Authorization", "Bearer official-key")));
        verify(http).postOnce(
            eq("https://api.deepseek.com/chat/completions"), bodyCaptor.capture(),
            eq(Map.of("Content-Type", "application/json",
                "Authorization", "Bearer official-key")), eq(Duration.ofMinutes(1)));
        List<Map<String, Object>> requestBodies = bodyCaptor.getAllValues();
        assertThat(requestBodies).hasSize(2);
        assertThat(requestBodies.get(0))
            .containsEntry("temperature", 0.0)
            .containsEntry("top_p", 1.0);
        assertThat(requestBodies.get(1))
            .containsEntry("temperature", 0.25)
            .containsEntry("top_p", 0.75);
        assertThat(output)
            .contains("DeepSeek 调用前")
            .contains("stage=planner")
            .contains("request={model=deepseek-v4-pro")
            .contains("content=prompt")
            .contains("DeepSeek 调用后")
            .contains("durationMs=")
            .contains("content=content")
            .contains("DeepSeek Token 使用量，stage=planner, model=deepseek-v4-pro")
            .contains("DeepSeek Token 使用量，stage=extractor, model=deepseek-v4-flash")
            .contains("prompt_tokens=120")
            .contains("completion_tokens=30")
            .contains("total_tokens=150")
            .contains("prompt_cache_hit_tokens=80")
            .contains("prompt_cache_miss_tokens=40")
            .contains("reasoning_tokens=10");
    }

    private Map<String, Object> response(String content) {
        return Map.of(
            "choices", java.util.List.of(Map.of("message", Map.of("content", content))),
            "usage", Map.of(
                "prompt_tokens", 120,
                "completion_tokens", 30,
                "total_tokens", 150,
                "prompt_cache_hit_tokens", 80,
                "prompt_cache_miss_tokens", 40,
                "completion_tokens_details", Map.of("reasoning_tokens", 10)));
    }
}
