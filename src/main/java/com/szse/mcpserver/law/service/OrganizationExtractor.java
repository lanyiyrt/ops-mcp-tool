package com.szse.mcpserver.law.service;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import com.szse.mcpserver.law.model.LawModels.TaggedQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrganizationExtractor {
    private final LawKnowledgeProperties properties;

    public List<TaggedQuery> tagAll(String originalQuery, List<String> subQueries) {
        List<TaggedQuery> result = new ArrayList<>();
        for (String query : subQueries) {
            result.add(new TaggedQuery(query, extractOne(query)));
        }
        log.info("机构提取完成，originalQuery={}, taggedQueries={}", originalQuery, result);
        return result;
    }

    private List<String> extractOne(String query) {
        return properties.getOrganizationMapping().stream()
            .filter(entry -> query.contains(entry.getShortName()) || query.contains(
                entry.getFullName()))
            .sorted(Comparator.comparingInt(
                    (LawKnowledgeProperties.OrganizationAlias entry) -> entry.getShortName().length())
                .reversed())
            .map(LawKnowledgeProperties.OrganizationAlias::getFullName)
            .distinct()
            .limit(1)
            .toList();
    }
}
