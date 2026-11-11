package com.szse.mcpserver.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "enterprise-profile")
public class EnterpriseProfileProperties {
    /**
     * 企业画像接口baseurl
     */
    private String baseUrl;

    /**
     * authorization请求头
     */
    private String authorization;

    /**
     * 是否启用企业画像mock数据
     */
    private boolean mockEnabled;
}
