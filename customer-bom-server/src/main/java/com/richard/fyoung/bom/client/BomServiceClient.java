package com.richard.fyoung.bom.client;

import com.richard.fyoung.bom.client.dto.ConvertExecuteRequest;
import com.richard.fyoung.bom.client.dto.ConvertResultResponse;
import com.richard.fyoung.bom.client.dto.ConvertUploadResponse;
import com.richard.fyoung.bom.client.dto.SupplementRequest;
import com.richard.fyoung.bom.client.dto.TemplateDetectResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * 现有 SpringBoot BOM 匹配服务 REST API Client。
 * <p>封装对现有服务的全部 HTTP 调用（见设计文档 §2.9 契约草案）。
 * P0 阶段仅提供方法骨架，实际调用在 P1 阶段实现。</p>
 *
 * <p>调用路径：{@code /api/bom-service/convert/*}</p>
 */
@Slf4j
@Component
public class BomServiceClient {

    private final RestTemplate restTemplate;

    /**
     * 显式构造器注入：{@code @Qualifier} 标在字段上时 Lombok 的 {@code @RequiredArgsConstructor}
     * 默认不会把它复制到构造器参数，存在多个 RestTemplate Bean 时会注入错对象。
     */
    public BomServiceClient(@Qualifier("bomServiceRestTemplate") RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /** 上传文件到现有服务，获取解析结果。 */
    public ConvertUploadResponse uploadFile(MultipartFile file, String customerCode, String dept) {
        throw new UnsupportedOperationException("BomServiceClient.uploadFile not implemented yet");
    }

    /** 检测匹配的客户转换模板。 */
    public TemplateDetectResponse detectTemplate(String fileId, String customerCode,
                                                 int sheetIndex, int headerRow) {
        throw new UnsupportedOperationException("BomServiceClient.detectTemplate not implemented yet");
    }

    /** 触发确定性匹配（Level 1~3 + 筛选 + 主替料），返回现有服务的 jobId。 */
    public String executeConvert(ConvertExecuteRequest request) {
        throw new UnsupportedOperationException("BomServiceClient.executeConvert not implemented yet");
    }

    /** 查询确定性匹配状态。 */
    public Map<String, Object> getConvertStatus(String extJobId) {
        throw new UnsupportedOperationException("BomServiceClient.getConvertStatus not implemented yet");
    }

    /** 获取确定性匹配结果（已匹配 + 未匹配行）。 */
    public ConvertResultResponse getConvertResult(String extJobId) {
        throw new UnsupportedOperationException("BomServiceClient.getConvertResult not implemented yet");
    }

    /** 补充 Agent 增强匹配结果（Level 0/4），触发筛选+主替料。 */
    public Map<String, Object> supplementResult(String extJobId, SupplementRequest request) {
        throw new UnsupportedOperationException("BomServiceClient.supplementResult not implemented yet");
    }

    /** 回写最终确认的早期 BOM。 */
    public Map<String, Object> writeEarlyBom(String extJobId, String reviewId) {
        throw new UnsupportedOperationException("BomServiceClient.writeEarlyBom not implemented yet");
    }

    /** 回写编码映射。 */
    public Map<String, Object> writeMapping(Map<String, Object> mappings) {
        throw new UnsupportedOperationException("BomServiceClient.writeMapping not implemented yet");
    }
}
