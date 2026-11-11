package com.szse.mcpserver.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "cninfo")
public class CninfoProperties {
    /**
     * 公告库baseurl
     */
    private String baseUrl;

    /**
     * 获取访问 token 的接口路径
     */
    private String tokenPath = "/api-cloud-platform/oauth2/token";

    /**
     * 公告检索接口路径
     */
    private String searchPath = "/api/bigdata/ai_announcement_retrieval_prod";

    /**
     * 公告原文预览页面地址
     */
    private String documentPreviewUrl =
        "http://lawqa.sscctest.com/lawqa/document-preview";

    /**
     * 公告检索默认返回条数
     */
    private int defaultTopK;

    /**
     * 是否在公告检索前获取并携带 access_token
     */
    private boolean tokenEnabled = true;

    /**
     * accessKey
     */
    private String accessKey;

    /**
     * accessSecret
     */
    private String accessSecret;
}
