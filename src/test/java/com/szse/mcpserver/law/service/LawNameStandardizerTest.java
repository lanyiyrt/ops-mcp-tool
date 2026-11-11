package com.szse.mcpserver.law.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LawNameStandardizerTest {

    private final LawNameStandardizer standardizer = new LawNameStandardizer();

    @Test
    void standardizesBookTitleSuffixAliasAndVotingKey() {
        assertThat(standardizer.standardize("《证券法》")).isEqualTo("中华人民共和国证券法");
        assertThat(standardizer.standardize(" 公司法.pdf ")).isEqualTo("中华人民共和国公司法");
        assertThat(standardizer.standardize("深圳证券交易所交易规则"))
            .isEqualTo("深圳证券交易所交易规则");
        assertThat(standardizer.canonicalKey("《某办法（2025年修订）》"))
            .isEqualTo("某办法");
        assertThat(standardizer.standardize(null)).isNull();
    }
}
