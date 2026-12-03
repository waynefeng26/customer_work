package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * BOM 转换 Agent 业务配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "bom")
public class BomProperties {

    /** 现有 SpringBoot BOM 匹配服务 URL */
    private String serviceUrl = "http://127.0.0.1:8080/jeecg-boot";

    /** 现有服务调用超时（秒） */
    private int serviceTimeoutSeconds = 600;

    /**
     * 匹配服务的固定转换模板 ID。
     * <p>匹配服务只维护了一套标准 BOM 模板（字段：客户物料编码、描述/规格、封装、位号、
     * 数量、单位、制造商名称1~10、制造商物料编码1~10 等）。
     * Agent 在调用匹配服务之前，需要先将客户原始 Excel 转换为该模板格式。</p>
     */
    private String transformTemplateId = "c1e57ffbffb34af99e22b794e92c5182";

    /** 部门料号前缀映射：key = 部门代码（如 "2"），value = 料号前缀（如 "20"） */
    private Map<String, String> deptPrefixes = Map.of("1", "10", "2", "20");

    /** 客供料前缀列表 */
    private List<String> customerSupplyPrefixes = List.of("1030", "2030");

    /** 关键料等级列表 */
    private List<String> keyMaterialRanks = List.of("A", "B", "CCRTL");

    /** 单任务 LLM 批次并发上限 */
    private int perJobLlmLimit = 3;

    // ===== Agent 编排配置（Harness 重构新增） =====

    /** 是否启用 Agent 驱动编排（false 时回退到原 pipeline 编排，用于灰度过渡） */
    private boolean agentEnabled = true;

    /** Agent 最大推理迭代轮次（maxIterations） */
    private int agentMaxIterations = 20;

    /** FlowGuard 中间件推理步数预算上限（超限熔断） */
    private int agentMaxSteps = 15;

    /** Agent 异步线程池核心线程数 */
    private int agentPoolCoreSize = 3;

    /** Agent 异步线程池最大线程数 */
    private int agentPoolMaxSize = 10;

    /** Agent 异步线程池队列容量 */
    private int agentPoolQueueCapacity = 50;

    /** Agent 线程池优雅关闭等待时间（秒） */
    private int agentPoolAwaitTerminationSeconds = 120;

    // ===== 以下为原 pipeline 配置（保留兼容，agentEnabled=false 时使用） =====

    /** Worker 轮询间隔（毫秒）（已弃用：Agent 模式下不再使用） */
    @Deprecated
    private long workerPollIntervalMs = 5000;

    /** 确定性步骤超时（分钟） */
    private int stepTimeoutMinutes = 10;

    /** LLM 批次超时（分钟） */
    private int llmBatchTimeoutMinutes = 3;

    /** 步骤级最大重试次数 */
    private int maxStepRetries = 3;

    /** 文件大小上限（字节），默认 20MB */
    private long maxFileSizeBytes = 20 * 1024 * 1024;

    /** BOM Agent LLM 配置 */
    private final Llm llm = new Llm();

    @Data
    public static class Llm {
        /** 模型厂商 */
        private String provider = "openai";
        /** 模型名 */
        private String name = "gpt-4o";
        /** API Key（空则回落环境变量 DASHSCOPE_API_KEY） */
        private String apiKey;
        /** 自定义端点 */
        private String baseUrl = "";
        /** 温度 */
        private double temperature = 0.1;
        /** 最大 token */
        private int maxTokens = 4096;
        /** 超时秒数 */
        private int timeoutSeconds = 60;
    }

    /** 是否启用参数匹配（第 4 级） */
    private boolean enableParamMatch = true;

    /** 是否启用交叉校验 */
    private boolean enableCrossCheck = true;

    /** 是否启用结果回写到现有匹配服务（supplement API 未确认前保持关闭） */
    private boolean enableSupplementWriteback = false;

    /**
     * MinIO 文件对外可访问的 URL 前缀。
     * <p>匹配服务通过此 URL 前缀 + objectKey 下载 Agent 转换好的标准 Excel。
     * 格式：{@code http://{host}:{port}/{bucket}}，不带尾部斜杠。</p>
     * <p>默认值对齐共享 minio-server 的 S3 API 端口 9000（9001 是 Web 控制台，不能用于对象读写），
     * bucket 为 bom-files。</p>
     */
    private String minioPublicUrl = "http://127.0.0.1:9000/bom-files";

    /**
     * BOM 文件专用 MinIO bucket。
     * <p>与 starter 的 attachment bucket 分开，BOM 文件单独管理。</p>
     */
    private String minioBucket = "bom-files";

    /** 权限数据源（admin-server）配置。 */
    private final Auth auth = new Auth();

    @Data
    public static class Auth {
        /** admin-server 地址，用于按当前登录 token 拉取权限码（GET /api/auth/permissions） */
        private String adminUrl = "http://127.0.0.1:8082";
        /** 调用 admin 的连接/读取超时（毫秒） */
        private int timeoutMs = 3000;
        /** 权限码本地缓存 TTL（秒）；admin 调整角色权限后最迟这么久在 BOM 生效 */
        private int permissionCacheTtlSeconds = 60;
    }

    /** Jev 物料分类配置。 */
    private final JevClassification jev = new JevClassification();

    @Data
    public static class JevClassification {
        /** 是否启用 Jev 分类（需 customer-work.typesafe.enabled=true 才生效） */
        private boolean enabled = true;
        /** 分类调用超时（毫秒） */
        private long timeoutMs = 2000;
        /** 熔断器：连续失败阈值 */
        private int circuitBreakerFailureThreshold = 3;
        /** 熔断器：打开后等待试探时间（毫秒） */
        private long circuitBreakerOpenDurationMs = 30000;
        /** 最低置信度阈值，低于此值视为分类失败 */
        private double minConfidence = 0.5;
        /** 单次 Jev 调用最大问题数（官方建议 ≤ 20） */
        private int batchSize = 20;
        /** L1 范围：默认 10~36，排除 30/34 */
        private Set<String> l1Scope = new LinkedHashSet<>(List.of(
                "10", "11", "12", "13", "14", "15", "16", "17", "18", "19",
                "20", "21", "22", "23", "24", "25", "26", "27", "28", "29",
                "31", "32", "33", "35", "36"));
        /** L1 排除列表（优先级高于 l1Scope） */
        private Set<String> l1Exclude = new LinkedHashSet<>(List.of("30", "34"));
    }
}
