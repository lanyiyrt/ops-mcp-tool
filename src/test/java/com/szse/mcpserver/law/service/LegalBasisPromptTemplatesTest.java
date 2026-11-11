package com.szse.mcpserver.law.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LegalBasisPromptTemplatesTest {

    private final LegalBasisPromptTemplates templates = new LegalBasisPromptTemplates();

    @Test
    void plannerPromptContainsExpertSchemaAndRequestValues() {
        String prompt = templates.plannerPrompt(3, "原始问题", "核心问题",
            "国有主体A（转让方）；上市公司（标的）", "间接控制上市公司；转让方式未明确");

        assertThat(prompt)
            .contains("\"candidate_regulations\"")
            .contains("\"rank\": 1")
            .contains("\"expert_types\": [\"securities_compliance\"]")
            .contains("exchange_rules")
            .contains("securities_compliance")
            .contains("laws_and_regulations")
            .contains("\"aliases\": [\"简称或其他可能名称\"]")
            .contains("最多 3 部法规")
            .contains("禁止输出 confidence")
            .contains("issuer 为“深圳证券交易所”的候选法规必须排在其他交易所发布的")
            .contains("原始问题：\n原始问题")
            .contains("核心问题：\n核心问题")
            .contains("实体：\n国有主体A（转让方）；上市公司（标的）")
            .contains("关键事实：\n间接控制上市公司；转让方式未明确")
            .doesNotContain("\"confidence\":")
            .doesNotContain("{{candidate_document_top_n}}", "{{query}}", "{{core_question}}",
                "{{entities}}", "{{key_facts}}");
    }

    @Test
    void extractorPromptContainsStrictJsonSchemaAndRequestValues() {
        String prompt = templates.extractorPrompt(
            "用户问题", "核心问题", "上市公司（标的）", "间接控制上市公司",
            "证券法", "laws_and_regulations", "第一条 法规原文");

        assertThat(prompt)
            .contains("\"rules\"")
            .contains("\"rule_number\": \"第xx条\"")
            .contains("\"relevance_score\": 5")
            .contains("候选法规专家来源：\nlaws_and_regulations")
            .contains("实体：\n上市公司（标的）")
            .contains("关键事实：\n间接控制上市公司")
            .contains("法规原文：\n第一条 法规原文")
            .doesNotContain("{{entities}}", "{{key_facts}}", "{{document_content}}");
    }
}
