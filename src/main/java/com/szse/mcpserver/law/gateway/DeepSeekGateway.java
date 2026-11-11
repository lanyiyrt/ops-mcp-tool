package com.szse.mcpserver.law.gateway;

import com.szse.mcpserver.config.LegalBasisSearchProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class DeepSeekGateway {
    private final LawHttpClient http;
    private final LegalBasisSearchProperties properties;

    public String plan(String prompt) {
        return complete("planner", properties.getPlanner(), prompt);
    }

    public String extract(String prompt) {
        return complete("extractor", properties.getExtractor(), prompt,
            properties.getExtractorRequestTimeout());
    }

    private String complete(String stage, LegalBasisSearchProperties.Model model, String prompt) {
        return complete(stage, model, prompt, null);
    }

    private String complete(String stage, LegalBasisSearchProperties.Model model, String prompt,
        Duration requestTimeout) {
        if (model.getUrl() == null || model.getUrl().isBlank()) {
            throw new IllegalStateException("DeepSeek 官方模型地址未配置");
        }
        if (model.getApiKey() == null || model.getApiKey().isBlank()) {
            throw new IllegalStateException("DeepSeek API Key 未配置，请设置 DEEPSEEK_API_KEY");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.getModel());
        body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
        body.put("temperature", model.getTemperature());
        body.put("top_p", model.getTopP());
        body.put("max_tokens", model.getMaxTokens());
        body.put("thinking", Map.of("type", model.isThinkingEnabled() ? "enabled" : "disabled"));
        body.put("response_format", Map.of("type", "json_object"));
        body.put("stream", false);

        long startedNanos = System.nanoTime();
        log.info("DeepSeek 调用前，stage={}, url={}, model={}", stage, model.getUrl(),
            model.getModel());
        log.debug("DeepSeek 调用前 request={}", body);
        Map<String, Object> response;
        try {
            response = requestTimeout == null ? http.postOnce(model.getUrl(), body, headers(model))
                : http.postOnce(model.getUrl(), body, headers(model), requestTimeout);
        } catch (RuntimeException e) {
            log.error("DeepSeek 调用后，stage={}, url={}, model={}, durationMs={}, error={}", stage,
                model.getUrl(), model.getModel(), elapsedMillis(startedNanos), e.getMessage(), e);
            throw e;
        }
        log.info("DeepSeek 调用后，stage={}, url={}, model={}, durationMs={}", stage,
            model.getUrl(), model.getModel(), elapsedMillis(startedNanos));
        JsonNode root = http.objectMapper().valueToTree(response);
        logUsage(stage, model.getModel(), root.path("usage"));
        String content = root.path("choices").path(0).path("message").path("content").asText("");
        log.info("DeepSeek 调用后，content={}", content);
        String reasoningContent = root.path("choices").path(0).path("message")
            .path("reasoning_content")
            .asText("");
        log.debug("DeepSeek 调用后，reasoning_content={}", reasoningContent);
        if (content.isBlank()) {
            throw new IllegalStateException("DeepSeek 响应缺少 choices[0].message.content");
        }
        return content;
    }

    private void logUsage(String stage, String model, JsonNode usage) {
        if (usage.isMissingNode() || usage.isNull()) {
            log.info("DeepSeek Token 使用量，stage={}, model={}, usage=未返回", stage, model);
            return;
        }
        log.info("DeepSeek Token 使用量，stage={}, model={}, prompt_tokens={}, "
                + "completion_tokens={}, total_tokens={}, prompt_cache_hit_tokens={}, "
                + "prompt_cache_miss_tokens={}, reasoning_tokens={}", stage, model,
            usage.path("prompt_tokens").asLong(0), usage.path("completion_tokens").asLong(0),
            usage.path("total_tokens").asLong(0), usage.path("prompt_cache_hit_tokens").asLong(0),
            usage.path("prompt_cache_miss_tokens").asLong(0),
            usage.path("completion_tokens_details").path("reasoning_tokens").asLong(0));
    }

    private Map<String, String> headers(LegalBasisSearchProperties.Model model) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Authorization", "Bearer " + model.getApiKey());
        return headers;
    }

    private static long elapsedMillis(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }
}
