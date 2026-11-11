package com.szse.mcpserver.law.service;

import com.szse.mcpserver.config.LegalBasisSearchProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.Tika;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class LegalDocumentTextExtractor {
    private final LegalBasisSearchProperties properties;

    public String extract(String fileName, byte[] content) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("下载的文档内容为空：" + fileName);
        }

        Metadata metadata = new Metadata();
        metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, fileName);
        long startedNanos = System.nanoTime();
        log.info("法规文件解析调用前，fileName={}, bytes={}", fileName, content.length);
        try (ByteArrayInputStream input = new ByteArrayInputStream(content)) {
            String text = new Tika().parseToString(input, metadata,
                Math.max(1, properties.getMaxDocumentChars()));
            if (text == null || text.isBlank()) {
                throw new IllegalStateException("未能从文档中解析出文本：" + fileName);
            }
            String result = text.strip();
            log.info(
                "法规文件解析调用后，fileName={}, bytes={}, textChars={}, durationMs={}",
                fileName, content.length, result.length(), elapsedMillis(startedNanos));
            return result;
        } catch (Exception e) {
            log.error("法规文件解析调用后，fileName={}, bytes={}, durationMs={}, error={}",
                fileName, content.length, elapsedMillis(startedNanos), e.getMessage(), e);
            if (e instanceof IllegalStateException illegalStateException) {
                throw illegalStateException;
            }
            throw new IllegalStateException("解析文档失败：" + fileName, e);
        }
    }

    private static long elapsedMillis(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }
}
