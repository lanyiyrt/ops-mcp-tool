package com.szse.mcpserver.law.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LegalCitationExtractorTest {
    private final LegalCitationExtractor extractor =
        new LegalCitationExtractor(new LawNameStandardizer());

    @Test
    void extractsAndDeduplicatesExplicitLawAndArticleCitations() {
        var citations = extractor.extract(
            "依据《证券法》第八十条，并结合《证券法》第八十条和《公司法》判断。");

        assertThat(citations).hasSize(2);
        assertThat(citations.getFirst())
            .extracting(LegalCitationExtractor.CitedLaw::name,
                LegalCitationExtractor.CitedLaw::articleNumber)
            .containsExactly("中华人民共和国证券法", "第八十条");
        assertThat(citations.get(1).name()).isEqualTo("中华人民共和国公司法");
    }
}
