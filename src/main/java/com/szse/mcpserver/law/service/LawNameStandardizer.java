package com.szse.mcpserver.law.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 法规名称标准化扩展点。
 *
 * <p>标准化结果用于法规查询；{@link #canonicalKey(String)} 进一步去除常见版本后缀，
 * 用于多次 Planner 输出的稳定投票。</p>
 */
@Component
@Slf4j
public class LawNameStandardizer {
    private static final Pattern FILE_SUFFIX = Pattern.compile(
        "(?i)\\.(doc|docx|pdf|txt|ofd|md)$");
    private static final Pattern REVISION_SUFFIX = Pattern.compile(
        "[（(](?:\\d{4}年[^）)]*(?:修订|修正|版)|现行有效)[）)]$");
    private static final Map<String, String> COMMON_ALIASES = Map.of(
        "证券法", "中华人民共和国证券法",
        "公司法", "中华人民共和国公司法",
        "企业国有资产法", "中华人民共和国企业国有资产法",
        "合伙企业法", "中华人民共和国合伙企业法");

    public String standardize(String lawName) {
        if (lawName == null) {
            return null;
        }
        String result = Normalizer.normalize(lawName, Normalizer.Form.NFKC).strip();
        result = FILE_SUFFIX.matcher(result).replaceFirst("");
        if (result.length() >= 2 && ((result.startsWith("《") && result.endsWith("》"))
            || (result.startsWith("〈") && result.endsWith("〉")))) {
            result = result.substring(1, result.length() - 1).strip();
        }
        result = result.replaceAll("[\\s\\p{Z}]+", "");
        result = COMMON_ALIASES.getOrDefault(result, result);
        log.debug("法规名称标准化完成，input={}, output={}", lawName, result);
        return result;
    }

    public String canonicalKey(String lawName) {
        String standardized = standardize(lawName);
        if (standardized == null) {
            return "";
        }
        return REVISION_SUFFIX.matcher(standardized).replaceFirst("")
            .replaceAll("[《》〈〉「」『』“”\"']", "")
            .toLowerCase();
    }
}
