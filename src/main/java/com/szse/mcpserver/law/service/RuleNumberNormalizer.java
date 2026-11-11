package com.szse.mcpserver.law.service;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Creates stable voting keys for statutory articles and exchange-rule numbers. */
public final class RuleNumberNormalizer {
    private static final String CHINESE_NUMBER = "零〇一二三四五六七八九十百千万亿两0-9";
    private static final Pattern ARTICLE = Pattern.compile(
        "第([" + CHINESE_NUMBER + "]+)条(?:之([" + CHINESE_NUMBER + "]+))?");
    private static final Pattern DECIMAL_RULE = Pattern.compile(
        "(?<!\\d)(\\d+(?:\\.\\d+){1,5})(?!\\d)");

    private RuleNumberNormalizer() {
    }

    public static String canonicalKey(String ruleNumber) {
        String normalized = normalize(ruleNumber);
        Matcher article = ARTICLE.matcher(normalized);
        if (article.find()) {
            String key = "article:" + chineseNumberValue(article.group(1));
            return article.group(2) == null ? key
                : key + "-" + chineseNumberValue(article.group(2));
        }
        Matcher decimal = DECIMAL_RULE.matcher(normalized);
        if (decimal.find()) {
            return "rule:" + decimal.group(1);
        }
        return "text:" + normalized.replaceAll("[\\s\\p{Z}]+", "").toLowerCase();
    }

    private static String normalize(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC)
            .replace('．', '.').replace('。', '.').strip();
    }

    private static long chineseNumberValue(String value) {
        if (value.chars().allMatch(Character::isDigit)) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                return Long.MAX_VALUE;
            }
        }
        long total = 0;
        long section = 0;
        long number = 0;
        boolean accumulatingDigits = false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            int digit = chineseDigit(character);
            if (digit >= 0) {
                number = accumulatingDigits ? number * 10 + digit : digit;
                accumulatingDigits = true;
                continue;
            }
            long unit = chineseUnit(character);
            if (unit < 10_000) {
                section += (number == 0 ? 1 : number) * unit;
            } else {
                section += number;
                total += (section == 0 ? 1 : section) * unit;
                section = 0;
            }
            number = 0;
            accumulatingDigits = false;
        }
        return total + section + number;
    }

    private static int chineseDigit(char value) {
        return switch (value) {
            case '零', '〇' -> 0;
            case '一' -> 1;
            case '二', '两' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> Character.isDigit(value) ? Character.digit(value, 10) : -1;
        };
    }

    private static long chineseUnit(char value) {
        return switch (value) {
            case '十' -> 10;
            case '百' -> 100;
            case '千' -> 1_000;
            case '万' -> 10_000;
            case '亿' -> 100_000_000;
            default -> throw new IllegalArgumentException("不支持的中文数字单位：" + value);
        };
    }
}
