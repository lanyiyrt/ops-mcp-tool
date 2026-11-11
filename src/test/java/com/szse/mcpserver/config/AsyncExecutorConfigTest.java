package com.szse.mcpserver.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncExecutorConfigTest {
    private ThreadPoolTaskExecutor executor;

    @AfterEach
    void tearDown() {
        MDC.clear();
        if (executor != null) {
            executor.shutdown();
        }
    }

    @Test
    void propagatesMdcToWorkerThreadWithoutLeakingIt() {
        executor = new AsyncExecutorConfig().lawSearchExecutor();
        executor.initialize();
        MDC.put(TraceIdFilter.TRACE_ID_MDC_KEY, "async-trace-123");

        String traceId = CompletableFuture.supplyAsync(
            () -> MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY), executor).join();

        assertThat(traceId).isEqualTo("async-trace-123");
        assertThat(MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY)).isEqualTo("async-trace-123");

        MDC.clear();
        String leakedTraceId = CompletableFuture.supplyAsync(
            () -> MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY), executor).join();
        assertThat(leakedTraceId).isNull();
    }
}
