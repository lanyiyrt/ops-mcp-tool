package com.szse.mcpserver.law.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RuleNumberNormalizerTest {
    @Test
    void normalizesStatutoryAndExchangeRuleNumbers() {
        assertThat(RuleNumberNormalizer.canonicalKey("第十二条第一款"))
            .isEqualTo("article:12");
        assertThat(RuleNumberNormalizer.canonicalKey("第12条"))
            .isEqualTo("article:12");
        assertThat(RuleNumberNormalizer.canonicalKey("第十二条之一"))
            .isEqualTo("article:12-1");
        assertThat(RuleNumberNormalizer.canonicalKey("第 6．3．20 条"))
            .isEqualTo("rule:6.3.20");
    }
}
