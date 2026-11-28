package com.richard.fyoung.bom.config;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * 现有 SpringBoot BOM 匹配服务的 HTTP Client 配置。
 * <p>Agent 通过此 RestTemplate 调用现有服务的 REST API（见设计文档 §2.9）。</p>
 */
@Configuration
public class BomServiceClientConfig {

    @Bean("bomServiceRestTemplate")
    public RestTemplate bomServiceRestTemplate(RestTemplateBuilder builder, BomProperties properties) {
        return builder
            .rootUri(properties.getServiceUrl())
            .setConnectTimeout(Duration.ofSeconds(10))
            .setReadTimeout(Duration.ofSeconds(properties.getServiceTimeoutSeconds()))
            .build();
    }
}
