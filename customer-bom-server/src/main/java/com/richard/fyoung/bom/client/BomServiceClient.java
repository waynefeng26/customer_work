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
     *
     * <p>该接口只返回 {@code Result.OK("添加成功！")}，<b>不返回记录 ID</b>；而实体主键是 ASSIGN_UUID，
     * 仅在 id 为空时由服务端生成。因此由调用方预先分配 id（未指定时这里生成 32 位 UUID），
     * 返回值就是这个 id——既能用于后续轮询，也让「添加超时、不确定是否成功」时可凭 id 查询核实。</p>
     *
     * @return BOM 记录 ID（用于后续轮询）
     */
    @SuppressWarnings("unchecked")
    public String createCustomerBom(CreateBomRequest request) {
        if (request.getTransformTemplateId() == null) {
            request.setTransformTemplateId(bomProperties.getTransformTemplateId());
        }
        if (request.getId() == null || request.getId().isBlank()) {
            request.setId(newBomId());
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
            String bomId = request.getId();
            log.info("createCustomerBom success: bomId={}", bomId);
            return bomId;
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("createCustomerBom failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    /** 生成与 jeecg ASSIGN_UUID 同形态的记录 ID（32 位无连字符）。 */
    public static String newBomId() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }

    // ==================== 文件上传 ====================

    /**
     * 经 jeecg 自带上传接口把文件传到匹配服务可直接读取的存储，返回可访问 URL。
     * 对应：POST /sys/common/upload?biz=temp（multipart，字段名 file）
     *
     * <p>匹配服务用裸 {@code new URL(importFilePath).openStream()} 下载文件，要求地址能被它所在机器匿名访问。
     * 走它自己的上传接口，返回的就是它自己的 MinIO 网关地址，无需我们的 MinIO 对其可达，也无需配置 bucket 权限。
     * jeecg 会在文件名后追加时间戳，同名重复上传不会覆盖。</p>
     *
     * @param fileName 文件名（含扩展名）
     */
    @SuppressWarnings("unchecked")
    public String uploadTempFile(String fileName, byte[] data) {
        org.springframework.util.LinkedMultiValueMap<String, Object> form =
            new org.springframework.util.LinkedMultiValueMap<>();
        form.add("file", new org.springframework.core.io.ByteArrayResource(data) {
            @Override
            public String getFilename() {
                return fileName;
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                "/sys/common/upload?biz=temp", HttpMethod.POST, new HttpEntity<>(form, headers), Map.class);
            Map<String, Object> body = response.getBody();
            if (body == null) {
                throw new BomServiceException("uploadTempFile: empty response body", 200, null);
            }
            Object message = body.get("message");
            String url = message == null ? "" : String.valueOf(message);
            if (!Boolean.TRUE.equals(body.get("success")) || !url.startsWith("http")) {
                throw new BomServiceException("uploadTempFile failed: " + (url.isBlank() ? "unknown" : url),
                    200, body.toString());
            }
            log.info("uploadTempFile success: {} ({} bytes) -> {}", fileName, data.length, url);
            return url;
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("uploadTempFile failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    // ==================== 状态查询 ====================

    /**
     * 按 id 查询转换记录，不存在时返回空（queryById 对不存在的 id 返回 success=false, result=null）。
     * 用于续跑时核实上一次「添加」是否真的落库。
     */
    @SuppressWarnings("unchecked")
    public java.util.Optional<BomStatusResponse> findConvertStatus(String bomId) {
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                "/bmcustomerbom/bmCustomerBom/queryById?id={bomId}",
                HttpMethod.GET, null, Map.class, bomId);
            Map<String, Object> body = response.getBody();
            if (body == null || body.get("result") == null) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(parseBomStatusFromResult(body));
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("findConvertStatus failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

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
            throw new BomServiceException("匹配服务未找到转换记录（queryById 无结果）: " + body.get("message"),
                200, body.toString());
        }
        return objectMapper.convertValue(result, BomStatusResponse.class);
    }
}
