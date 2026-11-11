package com.szse.mcpserver.law.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extracts user-explicit statute and article citations without model inference. */
@Component
public class LegalCitationExtractor {
    private static final String CHINESE_NUMBER = "零〇一二三四五六七八九十百千万亿两0-9";
    private static final Pattern CITATION = Pattern.compile(
        "《([^》]{2,100})》(?:\\s*(第[" + CHINESE_NUMBER + "]+条"
            + "(?:之[" + CHINESE_NUMBER + "]+)?))?");

    private final LawNameStandardizer lawNameStandardizer;

    public LegalCitationExtractor(LawNameStandardizer lawNameStandardizer) {
        this.lawNameStandardizer = lawNameStandardizer;
    }

    public List<CitedLaw> extract(String query) {
        Map<String, CitedLaw> citations = new LinkedHashMap<>();
        Matcher matcher = CITATION.matcher(query == null ? "" : query);
        while (matcher.find()) {
            String name = lawNameStandardizer.standardize(matcher.group(1));
            String article = matcher.group(2) == null ? "" : matcher.group(2);
            String lawKey = lawNameStandardizer.canonicalKey(name);
            String key = lawKey + "|" + RuleNumberNormalizer.canonicalKey(article);
            citations.putIfAbsent(key,
                new CitedLaw(name, lawKey, article, matcher.group()));
        }
        return new ArrayList<>(citations.values());
    }

    public record CitedLaw(String name, String lawKey, String articleNumber, String evidence) {
    }
}
