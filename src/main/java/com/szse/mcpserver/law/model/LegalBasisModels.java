package com.szse.mcpserver.law.model;

import java.util.List;

public final class LegalBasisModels {
    private LegalBasisModels() {
    }

    public record SearchRequest(
        String query,
        String coreQuestion,
        String entities,
        String keyFacts,
        int topN,
        List<String> tags) {

        public SearchRequest {
            query = query == null ? "" : query.trim();
            coreQuestion = coreQuestion == null ? "" : coreQuestion.trim();
            entities = entities == null ? "" : entities.trim();
            keyFacts = keyFacts == null ? "" : keyFacts.trim();
            tags = tags == null ? List.of() : List.copyOf(tags);
        }
    }
}
