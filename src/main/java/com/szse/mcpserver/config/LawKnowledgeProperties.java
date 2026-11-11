package com.szse.mcpserver.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
@Component
@ConfigurationProperties(prefix = "law-knowledge")
public class LawKnowledgeProperties {
  private int connectTimeoutSeconds = 10;
  private int requestTimeoutSeconds = 180;
  private int retryCount = 3;
  private LakeSearch lakeSearch = new LakeSearch();
  private JournalKnowledge journalKnowledge = new JournalKnowledge();
  private List<OrganizationAlias> organizationMapping = new ArrayList<>();

  public Duration connectTimeout() {
    return Duration.ofSeconds(connectTimeoutSeconds);
  }

  public Duration requestTimeout() {
    return Duration.ofSeconds(requestTimeoutSeconds);
  }

  @Data
  public static class LakeSearch {
    private String baseUrl;
    private String username;
    private String password;
    private String projectId;
    private String applicationId;
    private String ragRepositoryId;
    private String cookie;
    private int maxPageSize = 100;
    private boolean correlatedContextEnabled = true;
    private boolean insecureSkipTlsVerify;
    private boolean mockEnabled;
    private String mockResource = "classpath:law-mocks/lake-search-searchtext.json";
    private String mockFileSearchResource =
        "classpath:law-mocks/lake-search-files-search.json";
    private String mockDownloadResource;
    private Map<String, String> mockDownloadResources = new LinkedHashMap<>();
    private List<String> defaultTags = new ArrayList<>();

    public String apiBase() {
      return stripTrailingSlash(baseUrl) + "/v1/" + projectId + "/applications/" + applicationId + "/uni-search";
    }

    public String searchUrl() {
      return apiBase() + "/experience/searchtext";
    }

    private static String stripTrailingSlash(String value) {
      if (value == null || value.isBlank()) {
        throw new IllegalStateException("law-knowledge.lake-search.base-url 未配置");
      }
      return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
  }

  @Data
  public static class JournalKnowledge {
    private String username;
    private String password;
    private String repositoryId;
  }

  @Data
  public static class OrganizationAlias {
    private String shortName;
    private String fullName;
  }
}
