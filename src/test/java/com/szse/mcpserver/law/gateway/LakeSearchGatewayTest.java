package com.szse.mcpserver.law.gateway;

import com.szse.mcpserver.config.LawKnowledgeProperties;
import com.szse.mcpserver.law.model.LawModels.TaggedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class LakeSearchGatewayTest {
  @Mock LawHttpClient http;

  private LawKnowledgeProperties properties;
  private LakeSearchGateway gateway;

  @BeforeEach
  void setUp() {
    properties = new LawKnowledgeProperties();
    properties.getLakeSearch().setBaseUrl("https://lake.example");
    properties.getLakeSearch().setProjectId("project");
    properties.getLakeSearch().setApplicationId("application");
    properties.getLakeSearch().setMockEnabled(true);
    properties.getLakeSearch().setMockResource("classpath:law-mocks/lake-search-searchtext.json");
    gateway = new LakeSearchGateway(properties, http, new DefaultResourceLoader(),
        JsonMapper.builder().build());
  }

  @Test
  void searchUsesConfiguredMockWithoutCallingLakeSearch() {
    List<Map<String, Object>> chunks = gateway.search(
        new TaggedQuery("上市公司国有股权如何监督管理", List.of("国务院")),
        List.of(), "rag-repo", 30, true);

    assertThat(chunks).hasSize(10);
    assertThat(chunks.getFirst())
        .containsEntry("file_id", "8052cc4a60bf42d7dbda97d1645f3a82")
        .containsEntry("chunk_id", "298f71ba83894208bc75efe90c25f1f0")
        .containsEntry("sub_query", "上市公司国有股权如何监督管理")
        .containsEntry("score", 0.8515625);
    verifyNoInteractions(http);
  }

  @Test
  void correlationUsesMockChunkWithoutCallingDocumentApi() {
    List<Map<String, Object>> chunks = gateway.search(
        new TaggedQuery("上市公司国有股权", List.of()), List.of(), "rag-repo", 30, true);

    List<Map<String, Object>> correlated = gateway.getCorrelatedContext(chunks, "rag-repo", 2000);

    assertThat(correlated).hasSize(10);
    assertThat(String.valueOf(correlated.getFirst().get("extended_content")))
        .contains("第十三章　附　则")
        .contains("第七十四条");
    verifyNoInteractions(http);
  }

  @Test
  void retellingReadsSectionFromMockChunks() {
    String context = gateway.getContextBySearchText(
        "rag-repo",
        "《上市公司国有股权监督管理办法》第一章");

    assertThat(context)
        .contains("第一章　总　则（1）")
        .contains("第一条")
        .contains("第七条")
        .doesNotContain("第七十四条");
    verifyNoInteractions(http);
  }

  @Test
  void findsDocumentIdThenDownloadsFromDocumentEndpoint() {
    properties.getLakeSearch().setMockEnabled(false);
    String searchUrl =
        "https://lake.example/v1/project/applications/application/uni-search/law-repo/files/search";
    Map<String, String> headers = Map.of("Authorization", "Basic test");
    when(http.lakeHeaders()).thenReturn(headers);
    Map<String, Object> query =
        Map.of("file_name", "《信息披露办法》", "page_num", 1, "page_size", 10);
    when(http.get(searchUrl, query, headers)).thenReturn(Map.of(
        "total", 2,
        "files", List.of(
            Map.of("id", "old-error", "name", "信息披露办法.docx", "type", "docx",
                "status", "ERROR", "size", 100, "create_time", "10"),
            Map.of("id", "file-id", "name", "信息披露办法.pdf", "type", "pdf",
                "status", "SUCCESS", "size", 200, "create_time", "20"))));
    byte[] binary = "downloaded-document".getBytes();
    String downloadUrl =
        "https://lake.example/v1/project/applications/application/uni-search/files/file-id";
    when(http.getBytes(downloadUrl, headers)).thenReturn(binary);

    LakeSearchGateway.LakeSearchFile file =
        gateway.findDocument("law-repo", "《信息披露办法》");
    byte[] downloaded = gateway.downloadDocument(file.id());

    assertThat(file)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::status)
        .containsExactly("file-id", "信息披露办法.pdf", "SUCCESS");
    assertThat(downloaded).isSameAs(binary);
    verify(http).get(searchUrl, query, headers);
    verify(http).getBytes(downloadUrl, headers);
  }

  @Test
  void prefersSuccessfulDocumentThenLargestFile() {
    properties.getLakeSearch().setMockEnabled(false);
    String searchUrl =
        "https://lake.example/v1/project/applications/application/uni-search/law-repo/files/search";
    Map<String, String> headers = Map.of("Authorization", "Basic test");
    when(http.lakeHeaders()).thenReturn(headers);
    Map<String, Object> query =
        Map.of("file_name", "上市公司信息披露管理办法", "page_num", 1, "page_size", 10);
    when(http.get(searchUrl, query, headers)).thenReturn(Map.of(
        "total", 3,
        "files", List.of(
            Map.of("id", "small-success", "name", "【第226号令】《上市公司信息披露管理办法》.pdf", "type", "pdf",
                "status", "SUCCESS", "size", 25100, "create_time", "20"),
            Map.of("id", "large-success", "name", "上市公司信息披露管理办法（2025年修订）.pdf", "type", "pdf",
                "status", "SUCCESS", "size", 300000, "create_time", "1"),

            Map.of("id", "large-success", "name", "《上市公司信息披露管理办法》修订说明.pdf", "type", "pdf",
                "status", "SUCCESS", "size", 50000, "create_time", "10")
            )));

    LakeSearchGateway.LakeSearchFile file = gateway.findDocument("law-repo", "上市公司信息披露管理办法");

    assertThat(file.id()).isEqualTo("large-success");
    assertThat(file.size()).isEqualTo(300000);
  }

  @Test
  void opensStreamingDownloadWithConfiguredCredentialsAndWhitelistedHeaders() throws Exception {
    properties.getLakeSearch().setMockEnabled(false);
    String downloadUrl =
        "https://lake.example/v1/project/applications/application/uni-search/files/file-id";
    Map<String, String> lakeHeaders = Map.of(
        "Authorization", "Basic configured", "Cookie", "JSESSIONID=configured");
    when(http.lakeHeaders()).thenReturn(lakeHeaders);
    Map<String, String> expectedRequestHeaders = Map.of(
        "Authorization", "Basic configured",
        "Cookie", "JSESSIONID=configured",
        "Range", "bytes=0-99",
        "X-Trace-Id", "trace-1");
    byte[] binary = new byte[]{0, 1, 2, (byte) 255};
    when(http.getStream(downloadUrl, expectedRequestHeaders)).thenReturn(
        new LawHttpClient.DownloadResponse(206,
            Map.of("content-type", List.of("application/pdf"),
                "content-range", List.of("bytes 0-3/4")),
            new ByteArrayInputStream(binary)));

    try (LakeSearchGateway.DocumentDownload download = gateway.openDocumentDownload(
        "file-id", Map.of(
            "Range", "bytes=0-99",
            "X-Trace-Id", "trace-1",
            "Authorization", "Bearer caller-token"))) {
      assertThat(download.statusCode()).isEqualTo(206);
      assertThat(download.headers()).containsEntry("content-type", List.of("application/pdf"));
      assertThat(download.body().readAllBytes()).containsExactly(binary);
    }

    verify(http).getStream(downloadUrl, expectedRequestHeaders);
  }

  @Test
  void rejectsUnsafeDocumentIdBeforeCallingLakeSearch() {
    properties.getLakeSearch().setMockEnabled(false);

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> gateway.openDocumentDownload("../other-service", Map.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("格式不合法");

    verifyNoInteractions(http);
  }

  @Test
  void mockFindAndDownloadUseConfiguredResourcesWithoutCallingLakeSearch(CapturedOutput output) {
    properties.getLakeSearch().setMockDownloadResources(Map.of(
        "mock-listed-company-state-owned-equity-supervision",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-enterprise-state-owned-assets-transaction-supervision",
        "classpath:law-mocks/lake-search-searchtext.json",
        "mock-prc-enterprise-state-owned-assets-law",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-securities-company-internal-control-guidelines",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-securities-company-governance-guidelines",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-securities-company-supervision-regulations",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-prc-securities-law",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-szse-listed-company-disciplinary-action-standards",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-sse-listed-company-disciplinary-action-standards",
        "classpath:law-mocks/lake-search-files-search.json"));

    LakeSearchGateway.LakeSearchFile listedCompany =
        gateway.findDocument("law-repo", "《上市公司国有股权监督管理办法》");
    LakeSearchGateway.LakeSearchFile transaction =
        gateway.findDocument("law-repo", "企业国有资产交易监督管理办法.pdf");
    LakeSearchGateway.LakeSearchFile assetsLaw =
        gateway.findDocument("law-repo", "《中华人民共和国企业国有资产法》");
    List<LakeSearchGateway.LakeSearchFile> securitiesCompanyLaws = List.of(
        gateway.findDocument("law-repo", "《证券公司内部控制指引》"),
        gateway.findDocument("law-repo", "证券公司治理准则.pdf"),
        gateway.findDocument("law-repo", "证券公司监督管理条例"),
        gateway.findDocument("law-repo", "《中华人民共和国证券法》"));
    LakeSearchGateway.LakeSearchFile szseDisciplinaryStandards = gateway.findDocument(
        "law-repo", "深圳证券交易所上市公司自律监管指引第12号——纪律处分实施标准");
    LakeSearchGateway.LakeSearchFile sseDisciplinaryStandards = gateway.findDocument(
        "law-repo", "上海证券交易所上市公司自律监管指引第10号——纪律处分实施标准");

    assertThat(listedCompany)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::status)
        .containsExactly("mock-listed-company-state-owned-equity-supervision",
            "上市公司国有股权监督管理办法.pdf", "SUCCESS");
    assertThat(transaction)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::status)
        .containsExactly("mock-enterprise-state-owned-assets-transaction-supervision",
            "企业国有资产交易监督管理办法.pdf", "SUCCESS");
    assertThat(assetsLaw)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::status)
        .containsExactly("mock-prc-enterprise-state-owned-assets-law",
            "中华人民共和国企业国有资产法.pdf", "SUCCESS");
    assertThat(securitiesCompanyLaws)
        .extracting(LakeSearchGateway.LakeSearchFile::id)
        .containsExactly(
            "mock-securities-company-internal-control-guidelines",
            "mock-securities-company-governance-guidelines",
            "mock-securities-company-supervision-regulations",
            "mock-prc-securities-law");
    assertThat(szseDisciplinaryStandards)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-szse-listed-company-disciplinary-action-standards",
            "深圳证券交易所上市公司自律监管指引第12号——纪律处分实施标准.pdf", "pdf");
    assertThat(sseDisciplinaryStandards)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-sse-listed-company-disciplinary-action-standards",
            "上海证券交易所上市公司自律监管指引第10号——纪律处分实施标准.docx", "docx");
    assertThat(gateway.downloadDocument(listedCompany.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(transaction.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(assetsLaw.id())).isNotEmpty();
    securitiesCompanyLaws.forEach(
        file -> assertThat(gateway.downloadDocument(file.id())).isNotEmpty());
    assertThat(gateway.downloadDocument(szseDisciplinaryStandards.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(sseDisciplinaryStandards.id())).isNotEmpty();
    verifyNoInteractions(http);
    assertThat(output)
        .contains("LakeSearch 文档查询调用前")
        .contains("file_name=《上市公司国有股权监督管理办法》")
        .contains("LakeSearch 文档查询调用后")
        .contains("mock-listed-company-state-owned-equity-supervision")
        .contains("LakeSearch 文档下载调用前")
        .contains("LakeSearch 文档下载调用后")
        .contains("durationMs=")
        .contains("sha256=");
  }

  @Test
  void mockDownloadFallsBackToLegacySingleResource() {
    properties.getLakeSearch().setMockDownloadResource(
        "classpath:law-mocks/lake-search-files-search.json");

    byte[] downloaded =
        gateway.downloadDocument("mock-enterprise-state-owned-assets-transaction-supervision");

    assertThat(downloaded).isNotEmpty();
    verifyNoInteractions(http);
  }

  @Test
  void mockFindAndDownloadSupportExchangeDisciplinaryMeasures() {
    properties.getLakeSearch().setMockDownloadResources(Map.of(
        "mock-szse-regulatory-disciplinary-measures-2023",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-sse-disciplinary-regulatory-measures-2023",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-sse-disciplinary-action-standards-2023",
        "classpath:law-mocks/lake-search-files-search.json"));

    LakeSearchGateway.LakeSearchFile szseMeasures = gateway.findDocument(
        "law-repo", "深圳证券交易所自律监管措施和纪律处分实施办法（2023年修订）.pdf");
    LakeSearchGateway.LakeSearchFile sseMeasures = gateway.findDocument(
        "law-repo", "上海证券交易所纪律处分和监管措施实施办法（2023年修订）.docx");
    LakeSearchGateway.LakeSearchFile sseDisciplinaryStandards = gateway.findDocument(
        "law-repo", "上海证券交易所纪律处分实施标准（2023年修订）.docx");

    assertThat(szseMeasures)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-szse-regulatory-disciplinary-measures-2023",
            "深圳证券交易所自律监管措施和纪律处分实施办法（2023年修订）.pdf", "pdf");
    assertThat(sseMeasures)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-sse-disciplinary-regulatory-measures-2023",
            "上海证券交易所纪律处分和监管措施实施办法（2023年修订）.docx", "docx");
    assertThat(sseDisciplinaryStandards)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-sse-disciplinary-action-standards-2023",
            "上海证券交易所纪律处分实施标准（2023年修订）.docx", "docx");
    assertThat(gateway.downloadDocument(szseMeasures.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(sseMeasures.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(sseDisciplinaryStandards.id())).isNotEmpty();
    verifyNoInteractions(http);
  }

  @Test
  void mockFindAndDownloadSupportAssetSecuritizationRules() {
    properties.getLakeSearch().setMockDownloadResources(Map.of(
        "mock-securities-asset-securitization-business-rules",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-securities-asset-securitization-disclosure-guidelines",
        "classpath:law-mocks/lake-search-files-search.json"));

    LakeSearchGateway.LakeSearchFile businessRules = gateway.findDocument(
        "law-repo", "证券公司及基金管理公司子公司资产证券化业务管理规定");
    LakeSearchGateway.LakeSearchFile disclosureGuidelines = gateway.findDocument(
        "law-repo", "证券公司及基金管理公司子公司资产证券化业务信息披露指引");

    assertThat(businessRules)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-securities-asset-securitization-business-rules",
            "证券公司及基金管理公司子公司资产证券化业务管理规定.pdf", "pdf");
    assertThat(disclosureGuidelines)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-securities-asset-securitization-disclosure-guidelines",
            "证券公司及基金管理公司子公司资产证券化业务信息披露指引.pdf", "pdf");
    assertThat(gateway.downloadDocument(businessRules.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(disclosureGuidelines.id())).isNotEmpty();
    verifyNoInteractions(http);
  }

  @Test
  void mockFindAndDownloadSupportStockListingAndTransactionRules() {
    properties.getLakeSearch().setMockDownloadResources(Map.of(
        "mock-szse-stock-listing-rules",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-szse-listed-company-transactions-related-transactions-guideline-7",
        "classpath:law-mocks/lake-search-files-search.json",
        "mock-sse-stock-listing-rules",
        "classpath:law-mocks/lake-search-files-search.json"));

    LakeSearchGateway.LakeSearchFile szseListingRules = gateway.findDocument(
        "law-repo", "深圳证券交易所股票上市规则");
    LakeSearchGateway.LakeSearchFile transactionGuideline = gateway.findDocument(
        "law-repo", "深圳证券交易所上市公司自律监管指引第7号——交易与关联交易");
    LakeSearchGateway.LakeSearchFile sseListingRules = gateway.findDocument(
        "law-repo", "上海证券交易所股票上市规则");

    assertThat(szseListingRules)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-szse-stock-listing-rules",
            "深圳证券交易所股票上市规则.pdf", "pdf");
    assertThat(transactionGuideline)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly(
            "mock-szse-listed-company-transactions-related-transactions-guideline-7",
            "深圳证券交易所上市公司自律监管指引第7号——交易与关联交易.pdf", "pdf");
    assertThat(sseListingRules)
        .extracting(LakeSearchGateway.LakeSearchFile::id,
            LakeSearchGateway.LakeSearchFile::name,
            LakeSearchGateway.LakeSearchFile::type)
        .containsExactly("mock-sse-stock-listing-rules",
            "上海证券交易所股票上市规则.docx", "docx");
    assertThat(gateway.downloadDocument(szseListingRules.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(transactionGuideline.id())).isNotEmpty();
    assertThat(gateway.downloadDocument(sseListingRules.id())).isNotEmpty();
    verifyNoInteractions(http);
  }
}
