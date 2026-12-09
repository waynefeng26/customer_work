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
            // jeecg-boot 以 X-Access-Token 头鉴权，缺失/过期均返回 401；每次请求现取，便于后续改为按用户动态获取
            .additionalInterceptors((request, body, execution) -> {
                String token = properties.getServiceAccessToken();
                if (token != null && !token.isBlank()) {
                    request.getHeaders().set("X-Access-Token", token);
                }
                // classpath 上有 XML 转换器时 Accept 可能带 XML，jeecg-boot 只返回 JSON，这里强制
                request.getHeaders().setAccept(java.util.List.of(org.springframework.http.MediaType.APPLICATION_JSON));
                return execution.execute(request, body);
            })
            .setConnectTimeout(Duration.ofSeconds(10))
            .setReadTimeout(Duration.ofSeconds(properties.getServiceTimeoutSeconds()))
            .build();
    }
}
