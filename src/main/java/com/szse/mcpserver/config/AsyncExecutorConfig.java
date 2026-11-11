package com.szse.mcpserver.config;

import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;

@Configuration
public class AsyncExecutorConfig {

    @Bean(name = "lawSearchExecutor")
    public ThreadPoolTaskExecutor lawSearchExecutor() {
        int poolSize = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));
        return taskExecutor(poolSize, 100, "law-search-");
    }

    @Bean(name = "legalBasisDocumentExecutor")
    public ThreadPoolTaskExecutor legalBasisDocumentExecutor(
        LegalBasisSearchProperties properties) {
        return taskExecutor(properties.getDocumentConcurrency(),
            properties.getExecutorQueueCapacity(), "legal-basis-document-");
    }

    @Bean(name = "legalBasisPlannerExecutor")
    public ThreadPoolTaskExecutor legalBasisPlannerExecutor(
        LegalBasisSearchProperties properties) {
        return taskExecutor(properties.getConsensus().getPlanner().getConcurrency(),
            properties.getExecutorQueueCapacity(), "legal-basis-planner-");
    }

    @Bean(name = "legalBasisExtractorExecutor")
    public ThreadPoolTaskExecutor legalBasisExtractorExecutor(
        LegalBasisSearchProperties properties) {
        return taskExecutor(properties.getExtractorConcurrency(),
            properties.getExecutorQueueCapacity(), "legal-basis-extractor-");
    }

    @Bean(name = "legalBasisExtractorAttemptExecutor")
    public ThreadPoolTaskExecutor legalBasisExtractorAttemptExecutor(
        LegalBasisSearchProperties properties) {
        return taskExecutor(properties.getConsensus().getExtractor().getAttemptConcurrency(),
            properties.getExecutorQueueCapacity(), "legal-basis-extractor-attempt-");
    }

    private ThreadPoolTaskExecutor taskExecutor(int concurrency, int queueCapacity,
        String threadNamePrefix) {
        int poolSize = Math.max(1, concurrency);
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(poolSize);
        executor.setMaxPoolSize(poolSize);
        executor.setQueueCapacity(Math.max(0, queueCapacity));
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.setTaskDecorator(new MdcTaskDecorator());
        return executor;
    }

    private static final class MdcTaskDecorator implements TaskDecorator {
        @Override
        public Runnable decorate(Runnable runnable) {
            Map<String, String> callerContext = MDC.getCopyOfContextMap();
            return () -> {
                Map<String, String> executorContext = MDC.getCopyOfContextMap();
                try {
                    restoreContext(callerContext);
                    runnable.run();
                } finally {
                    restoreContext(executorContext);
                }
            };
        }

        private static void restoreContext(Map<String, String> context) {
            if (context == null || context.isEmpty()) {
                MDC.clear();
            } else {
                MDC.setContextMap(context);
            }
        }
    }
}
