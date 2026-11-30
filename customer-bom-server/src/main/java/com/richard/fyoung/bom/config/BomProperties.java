package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * BOM 转换 Agent 业务配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "bom")
public class BomProperties {

    /** 现有 SpringBoot BOM 匹配服务 URL */
    private String serviceUrl = "http://127.0.0.1:8080";

    /** 现有服务调用超时（秒） */
    private int serviceTimeoutSeconds = 600;

    /** 部门料号前缀映射：key = 部门代码（如 "2"），value = 料号前缀（如 "20"） */
    private Map<String, String> deptPrefixes = Map.of("1", "10", "2", "20");

    /** 客供料前缀列表 */
    private List<String> customerSupplyPrefixes = List.of("1030", "2030");

    /** 关键料等级列表 */
    private List<String> keyMaterialRanks = List.of("A", "B", "CCRTL");

    /** 单任务 LLM 批次并发上限 */
    private int perJobLlmLimit = 3;

    /** Worker 轮询间隔（毫秒） */
    private long workerPollIntervalMs = 5000;

    /** 确定性步骤超时（分钟） */
    private int stepTimeoutMinutes = 10;

    /** LLM 批次超时（分钟） */
    private int llmBatchTimeoutMinutes = 3;

    /** 步骤级最大重试次数 */
    private int maxStepRetries = 3;

    /** 文件大小上限（字节），默认 20MB */
    private long maxFileSizeBytes = 20 * 1024 * 1024;

    /** 是否启用参数匹配（第 4 级） */
    private boolean enableParamMatch = true;

    /** 是否启用交叉校验 */
    private boolean enableCrossCheck = true;
}
