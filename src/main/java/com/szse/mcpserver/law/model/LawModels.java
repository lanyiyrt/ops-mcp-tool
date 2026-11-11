package com.szse.mcpserver.law.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LawModels {
    private LawModels() {
    }

    public record QueryRequest(String query, List<String> tags) {
        public QueryRequest {
            query = query == null ? "" : query.trim();
            tags = tags == null ? List.of() : List.copyOf(tags);
        }
    }

    public record QueryResult(int errorFlag, String answer, String mode, List<String> subQueries) {
        public QueryResult {
            answer = answer == null ? "" : answer;
            subQueries = subQueries == null ? List.of() : List.copyOf(subQueries);
        }
    }

    public record TaggedQuery(String query, List<String> tags) {
        public TaggedQuery {
            tags = tags == null ? List.of() : List.copyOf(tags);
        }
    }

    public record QueryChunks(String query, List<Map<String, Object>> chunks) {
        public QueryChunks {
            chunks = chunks == null ? List.of() : List.copyOf(chunks);
        }
    }

    public static final class QueryMemory {
        private final String originalQuery;
        private final List<String> subQueries = new ArrayList<>();
        private final List<TaggedQuery> taggedQueries = new ArrayList<>();
        private final List<QueryChunks> subQueryChunks = new ArrayList<>();
        private final List<Map<String, Object>> allChunks = new ArrayList<>();
        private final List<Map<String, Object>> correlatedChunks = new ArrayList<>();

        public QueryMemory(String originalQuery) {
            this.originalQuery = originalQuery;
        }

        public String originalQuery() {
            return originalQuery;
        }

        public List<String> subQueries() {
            return subQueries;
        }

        public List<TaggedQuery> taggedQueries() {
            return taggedQueries;
        }

        public List<QueryChunks> subQueryChunks() {
            return subQueryChunks;
        }

        public List<Map<String, Object>> allChunks() {
            return allChunks;
        }

        public List<Map<String, Object>> correlatedChunks() {
            return correlatedChunks;
        }
    }

    public static Map<String, Object> mutableMap(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
        }
        return result;
    }
}
