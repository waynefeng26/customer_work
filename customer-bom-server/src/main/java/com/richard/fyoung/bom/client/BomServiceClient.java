package com.richard.fyoung.bom.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.dto.*;
import com.richard.fyoung.bom.config.BomProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * 现有 SpringBoot BOM 匹配服务 REST API Client。
 * <p>封装对现有 BOM 匹配服务（JeecgBoot oembom 模块）的全部 HTTP 调用。</p>
 *
 * <h3>调用流程</h3>
 * <ol>
 *   <li>Agent 将客户原始 Excel 转换为标准模板格式（由 {@code ExcelConvertService} 负责）</li>
 *   <li>上传转换后的 Excel 到 MinIO，获取文件 URL</li>
 *   <li>调用 {@link #createCustomerBom} 触发匹配（异步）</li>
 *   <li>轮询 {@link #getConvertStatus} 等待完成</li>
 *   <li>调用 {@link #getEarlyBomList} 拉取匹配结果</li>
 * </ol>
 */
@Slf4j
@Component
public class BomServiceClient {

    private final RestTemplate restTemplate;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    public BomServiceClient(@Qualifier("bomServiceRestTemplate") RestTemplate restTemplate,
                            BomProperties bomProperties,
                            ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.bomProperties = bomProperties;
        this.objectMapper = objectMapper;
    }

    // ==================== 核心流程（单接口完成匹配） ====================

    /**
     * 触发 BOM 转换匹配（单接口完成全流程）。
     * 对应：POST /bmcustomerbom/bmCustomerBom/add
     * @return BOM 记录 ID（用于后续轮询）
     */
    @SuppressWarnings("unchecked")
    public String createCustomerBom(CreateBomRequest request) {
        if (request.getTransformTemplateId() == null) {
            request.setTransformTemplateId(bomProperties.getTransformTemplateId());
        }
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                "/bmcustomerbom/bmCustomerBom/add",
                HttpMethod.POST,
                jsonEntity(request),
                Map.class);

            Map<String, Object> body = response.getBody();
            if (body == null) {
                throw new BomServiceException("createCustomerBom: empty response body", 200, null);
            }
            boolean success = Boolean.TRUE.equals(body.get("success"));
            if (!success) {
                throw new BomServiceException(
                    "createCustomerBom failed: " + body.getOrDefault("message", "unknown"),
                    200, body.toString());
            }
            Object result = body.get("result");
            String bomId = result != null ? String.valueOf(result) : "";
            log.info("createCustomerBom success: bomId={}", bomId);
            return bomId;
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("createCustomerBom failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    // ==================== 状态查询 ====================

    /**
     * 查询转换状态。
     * 对应：GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}
     * transformHrtBom: 0=完成, 1=转换中, 2=失败
     */
    @SuppressWarnings("unchecked")
    public BomStatusResponse getConvertStatus(String bomId) {
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                "/bmcustomerbom/bmCustomerBom/queryById?id={bomId}",
                HttpMethod.GET, null, Map.class, bomId);

            Map<String, Object> body = response.getBody();
            if (body == null) {
                throw new BomServiceException("getConvertStatus: empty response body", 200, null);
            }
            return parseBomStatusFromResult(body);
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("getConvertStatus failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    // ==================== 结果查询 ====================

    /**
     * 分页查询匹配结果（已匹配+未匹配行）。
     * 对应：GET /bom/bmHetEarlyBom/list
     */
    public EarlyBomPageResponse getEarlyBomList(EarlyBomQuery query) {
        try {
            StringBuilder url = new StringBuilder("/bom/bmHetEarlyBom/list?custNo=")
                .append(query.getCustNo())
                .append("&importNo=").append(query.getImportNo())
                .append("&pageNo=").append(query.getPageNo())
                .append("&pageSize=").append(query.getPageSize());
            if (query.getStatus() != null) url.append("&status=").append(query.getStatus());
            if (query.getMajor() != null) url.append("&major=").append(query.getMajor());

            ResponseEntity<EarlyBomPageResponse> response = restTemplate.exchange(
                url.toString(), HttpMethod.GET, null, EarlyBomPageResponse.class);
            return response.getBody();
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("getEarlyBomList failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    // ==================== Agent 增强写回（P3/P4/P6 阶段实现） ====================

    @SuppressWarnings("unchecked")
    public Map<String, Object> supplementResult(String bomId, SupplementRequest request) {
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                    "/bom/bmHetEarlyBom/supplement?bomId=" + bomId,
                    HttpMethod.POST, jsonEntity(request), Map.class);
            Map<String, Object> body = response.getBody();
            log.info("supplementResult for bomId={}: {}", bomId,
                    body != null ? body.getOrDefault("message", "ok") : "null");
            return body != null ? body : Map.of();
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("supplementResult failed: " + e.getStatusCode(),
                    e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    public Map<String, Object> writeEarlyBom(String bomId, String reviewId) {
        throw new UnsupportedOperationException("writeEarlyBom: P6 阶段实现");
    }

    public Map<String, Object> writeMapping(Map<String, Object> mappings) {
        throw new UnsupportedOperationException("writeMapping: P6 阶段实现");
    }

    /**
     * 显式声明 JSON：classpath 上存在 jackson-dataformat-xml 时，RestTemplate 会按 Accept 把请求体序列化成 XML，
     * 而 jeecg-boot 只认 JSON。
     */
    private static <T> HttpEntity<T> jsonEntity(T body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
        return new HttpEntity<>(body, headers);
    }

    @SuppressWarnings("unchecked")
    private BomStatusResponse parseBomStatusFromResult(Map<String, Object> body) {
        Object result = body.get("result");
        if (result == null) {
            throw new BomServiceException("getConvertStatus: result is null", 200, body.toString());
        }
        return objectMapper.convertValue(result, BomStatusResponse.class);
    }
}
