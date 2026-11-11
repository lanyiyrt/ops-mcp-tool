package com.szse.mcpserver.law.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 法律依据检索提示词内存仓库。
 *
 * <p>Spring 创建该组件时一次性从 classpath 加载提示词。后续请求只在内存中完成变量替换，
 * 不再读取文件。</p>
 */
@Component
@Slf4j
public class LegalBasisPromptTemplates {
    private static final String PLANNER_RESOURCE =
        "law-prompts/legal-basis/planner_prompt.txt";
    private static final String EXTRACTOR_RESOURCE =
        "law-prompts/legal-basis/extractor_prompt.txt";
    private static final Pattern PLACEHOLDER =
        Pattern.compile("\\{\\{([a-z][a-z0-9_]*)}}");

    private final String plannerTemplate;
    private final String extractorTemplate;

    public LegalBasisPromptTemplates() {
        plannerTemplate = load(PLANNER_RESOURCE);
        extractorTemplate = load(EXTRACTOR_RESOURCE);
        log.info("法律依据检索提示词已加载到内存，plannerChars={}, extractorChars={}",
            plannerTemplate.length(), extractorTemplate.length());
    }

    public String plannerPrompt(
        int candidateDocumentTopN, String query, String coreQuestion,
        String entities, String keyFacts) {
        return render(plannerTemplate, Map.of(
            "candidate_document_top_n", String.valueOf(candidateDocumentTopN),
            "query", value(query),
            "core_question", value(coreQuestion),
            "entities", value(entities),
            "key_facts", value(keyFacts)));
    }

    public String extractorPrompt(
        String query, String coreQuestion, String entities, String keyFacts,
        String lawName, String expertTypes, String documentContent) {
        return render(extractorTemplate, Map.of(
            "query", value(query),
            "core_question", value(coreQuestion),
            "entities", value(entities),
            "key_facts", value(keyFacts),
            "law_name", value(lawName),
            "expert_types", value(expertTypes),
            "document_content", value(documentContent)));
    }

    private String load(String location) {
        try {
            return new ClassPathResource(location).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("加载法律依据检索提示词失败：" + location, e);
        }
    }

    private String render(String template, Map<String, String> values) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder(template.length());
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!values.containsKey(name)) {
                throw new IllegalStateException("提示词变量未提供：" + name);
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(values.get(name)));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
