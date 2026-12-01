package com.richard.fyoung.bom.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.enhance.MaterialCategoryService;
import com.richard.fyoung.bom.enhance.classify.JevLevel1Classifier;
import com.richard.fyoung.bom.enhance.classify.Level1Classifier;
import com.richard.fyoung.bom.enhance.classify.LlmLevel1Classifier;
import com.richard.fyoung.bom.enhance.param.JevMaterialClassifier;
import com.richard.fyoung.bom.enhance.param.LlmMaterialClassifier;
import com.richard.fyoung.bom.enhance.param.MaterialClassifier;
import com.richard.fyoung.customerwork.capability.typesafe.JevCircuitBreaker;
import com.richard.fyoung.customerwork.capability.typesafe.SystemOneClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Jev 物料分类条件装配。
 * <p>当 starter 的 {@code customer-work.typesafe.enabled=true} 且 BOM 的 {@code bom.jev.enabled=true} 时，
 * 装配 Jev 实现为 {@code @Primary}，替换 LLM 默认实现。</p>
 *
 * <p>装配矩阵：
 * <ul>
 *   <li>typesafe.enabled=true + bom.jev.enabled=true → JevLevel1Classifier + JevMaterialClassifier</li>
 *   <li>typesafe.enabled=true + bom.jev.enabled=false → LlmLevel1Classifier + LlmMaterialClassifier</li>
 *   <li>typesafe.enabled=false → LlmLevel1Classifier + LlmMaterialClassifier</li>
 * </ul></p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "bom.jev", name = "enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(SystemOneClient.class)
public class BomJevConfiguration {

    @Bean
    @Primary
    public Level1Classifier jevLevel1Classifier(
            SystemOneClient systemOneClient,
            LlmLevel1Classifier llmFallback,
            BomProperties bomProperties,
            MaterialCategoryService categoryService) {
        JevCircuitBreaker breaker = new JevCircuitBreaker(
                bomProperties.getJev().getCircuitBreakerFailureThreshold(),
                bomProperties.getJev().getCircuitBreakerOpenDurationMs(),
                System::currentTimeMillis);
        return new JevLevel1Classifier(
                systemOneClient, llmFallback, breaker, bomProperties, categoryService);
    }

    @Bean
    @Primary
    public MaterialClassifier jevMaterialClassifier(
            SystemOneClient systemOneClient,
            LlmMaterialClassifier llmFallback,
            BomProperties bomProperties) {
        JevCircuitBreaker breaker = new JevCircuitBreaker(
                bomProperties.getJev().getCircuitBreakerFailureThreshold(),
                bomProperties.getJev().getCircuitBreakerOpenDurationMs(),
                System::currentTimeMillis);
        return new JevMaterialClassifier(
                systemOneClient, llmFallback, breaker, bomProperties);
    }
}
