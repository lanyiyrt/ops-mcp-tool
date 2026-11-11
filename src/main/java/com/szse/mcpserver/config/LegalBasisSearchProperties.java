package com.szse.mcpserver.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Data
@Component
@ConfigurationProperties(prefix = "legal-basis-search")
public class LegalBasisSearchProperties {
    private String documentPreviewUrl =
        "http://lawqa.sscctest.com/lawqa/document-preview";
    private Model planner = new Model("https://api.deepseek.com/chat/completions",
        "deepseek-v4-pro", 8000, true);
    private Model extractor = new Model("https://api.deepseek.com/chat/completions",
        "deepseek-v4-flash", 16000, false);
    private String repositoryId;
    /**
     * Optional override for the number of legal-basis rules returned by the MCP tool.
     * When unset, the value supplied by the tool caller is used.
     */
    private Integer topN;
    private int candidateDocumentTopN = 3;
    private int minimumRelevanceScore = 3;
    private boolean filterUnverifiedRules = true;
    private int articleBatchMaxChars = 24000;
    private int maxBatchesPerDocument = 8;
    private int maxDocumentChars = 2_000_000;
    private int documentConcurrency = 4;
    private int extractorConcurrency = 3;
    private int executorQueueCapacity = 100;
    private Duration extractorRequestTimeout = Duration.ofMinutes(1);
    private Consensus consensus = new Consensus();

    @Data
    public static class Consensus {
        private Planner planner = new Planner();
        private Extractor extractor = new Extractor();
    }

    @Data
    public static class Planner {
        private boolean enabled = true;
        private int initialAttempts = 2;
        private int maxAttempts = 3;
        private double agreementThreshold = 0.8;
        private int minimumVotes = 2;
        private int attemptCandidateTopN = 3;
        private int concurrency = 2;
    }

    @Data
    public static class Extractor {
        private boolean enabled = true;
        private int initialAttempts = 3;
        private int maxAttempts = 3;
        private double agreementThreshold = 1.0;
        private int minimumVotes = 2;
        private boolean retainExplicitCitationSingleton = true;
        /** Global thread limit for model attempts inside extraction batches. */
        private int attemptConcurrency = 9;
    }

    @Data
    public static class Model {
        private String url;
        private String model;
        private String apiKey;
        private int maxTokens;
        private double temperature = 0.0;
        private double topP = 1;
        private boolean thinkingEnabled;

        public Model() {
        }

        public Model(String url, String model, int maxTokens, boolean thinkingEnabled) {
            this.url = url;
            this.model = model;
            this.maxTokens = maxTokens;
            this.thinkingEnabled = thinkingEnabled;
        }
    }
}
