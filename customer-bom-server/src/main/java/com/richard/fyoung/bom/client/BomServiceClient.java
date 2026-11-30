package com.richard.fyoung.bom.client;

import com.richard.fyoung.bom.client.dto.*;
import com.richard.fyoung.bom.config.BomProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * 现有 SpringBoot BOM 匹配服务 REST API Client。
 * <p>封装对现有 BOM 匹配服务（JeecgBoot oembom 模块）的全部 HTTP 调用。</p>
 *
 * <h3>与 V2 计划的差异说明</h3>
 * <p>原计划将上传/模板检测/执行匹配设计为 3 个独立 API，但经代码审查确认：
 * 现有匹配服务通过单一接口 {@code POST /bmcustomerbom/bmCustomerBom/add}
 * 一步完成 Excel 解析、列映射、Level 1~3 匹配、筛选、主替料排序。</p>
 *
 * <h3>调用流程</h3>
 * <ol>
 *   <li>Agent 将客户原始 Excel 转换为标准模板格式（由 {@code ExcelConvertService} 负责）</li>
 *   <li>上传转换后的 Excel 到 MinIO，获取文件 URL</li>
 *   <li>调用 {@link #createCustomerBom} 触发匹配（异步）</li>
 *   <li>轮询 {@link #getConvertStatus} 等待完成</li>
 *   <li>调用 {@link #getEarlyBomList} 拉取匹配结果</li>
 * </ol>
 *
 * <p>P0 阶段仅提供方法骨架，实际 HTTP 调用在 P1 阶段实现。</p>
 */
@Slf4j
@Component
public class BomServiceClient {

    private final RestTemplate restTemplate;
    private final BomProperties bomProperties;

    public BomServiceClient(@Qualifier("bomServiceRestTemplate") RestTemplate restTemplate,
                            BomProperties bomProperties) {
        this.restTemplate = restTemplate;
        this.bomProperties = bomProperties;
    }

    // ==================== 核心流程（单接口完成匹配） ====================

    /**
     * 触发 BOM 转换匹配。
     * <p>调用 {@code POST /bmcustomerbom/bmCustomerBom/add}，一步完成：
     * Excel 解析 → 模板映射 → 合并/拆分 → Level 1~3 匹配 → 筛选 → 主替料排序。</p>
     *
     * <p>匹配过程为异步，接口返回后需要通过 {@link #getConvertStatus} 轮询状态。</p>
     *
     * @param request 包含文件 URL、客户编码、模板 ID、筛选参数等
     * @return 匹配服务创建的 BOM 记录 ID（用于后续状态查询和结果拉取）
     */
    public String createCustomerBom(CreateBomRequest request) {
        // P1 阶段实现：POST /bmcustomerbom/bmCustomerBom/add
        // 注意：request.transformTemplateId 应使用 bomProperties.getTransformTemplateId()
        throw new UnsupportedOperationException("BomServiceClient.createCustomerBom not implemented yet");
    }

    // ==================== 状态查询 ====================

    /**
     * 查询 BOM 转换状态。
     * <p>调用 {@code GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}}。</p>
     *
     * <p>状态判断：
     * <ul>
     *   <li>{@code transformHrtBom = 1} → 转换中，继续轮询</li>
     *   <li>{@code transformHrtBom = 0} → 转换完成，可以拉取结果</li>
     *   <li>{@code transformHrtBom = 2} → 转换失败</li>
     * </ul>
     * </p>
     *
     * @param bomId 由 {@link #createCustomerBom} 返回的 BOM ID
     * @return 状态信息，包含 importNo（后续查询结果需要）
     */
    public BomStatusResponse getConvertStatus(String bomId) {
        // P1 阶段实现：GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}
        throw new UnsupportedOperationException("BomServiceClient.getConvertStatus not implemented yet");
    }

    // ==================== 结果查询 ====================

    /**
     * 分页查询 BOM 匹配结果（已匹配 + 未匹配行）。
     * <p>调用 {@code GET /bom/bmHetEarlyBom/list}。</p>
     *
     * <p>查询必须提供 {@code custNo} 和 {@code importNo}（从 {@link BomStatusResponse} 获取），
     * 可选通过 {@code status} 筛选：0=未匹配、1=已匹配、null=全部。</p>
     *
     * @param query 查询参数
     * @return 分页结果，包含每行的客户侧信息和 HET 匹配结果
     */
    public EarlyBomPageResponse getEarlyBomList(EarlyBomQuery query) {
        // P1 阶段实现：GET /bom/bmHetEarlyBom/list?custNo={}&importNo={}&pageNo={}&pageSize={}
        throw new UnsupportedOperationException("BomServiceClient.getEarlyBomList not implemented yet");
    }

    // ==================== Agent 增强写回 ====================

    /**
     * 补充 Agent 增强匹配结果（Level 0 历史 / Level 4 参数匹配），触发筛选+主替料。
     * <p>将 Agent 增强层找到的候选物料写入匹配服务的 {@code bm_het_early_bom} 表，
     * 并触发匹配服务的筛选和主替料逻辑。</p>
     *
     * <p>对应匹配服务的编辑/批量替代料接口。</p>
     *
     * @param bomId   客户 BOM ID
     * @param request 增强候选列表
     * @return 操作结果
     */
    public Map<String, Object> supplementResult(String bomId, SupplementRequest request) {
        // P3 阶段实现
        throw new UnsupportedOperationException("BomServiceClient.supplementResult not implemented yet");
    }

    /**
     * 回写最终确认的早期 BOM。
     * <p>审核完成后，将最终确认结果更新回匹配服务。</p>
     *
     * @param bomId    客户 BOM ID
     * @param reviewId 审核 ID
     * @return 操作结果
     */
    public Map<String, Object> writeEarlyBom(String bomId, String reviewId) {
        // P6 阶段实现
        throw new UnsupportedOperationException("BomServiceClient.writeEarlyBom not implemented yet");
    }

    /**
     * 回写编码映射到匹配服务。
     * <p>审核确认后沉淀的「客户料号→HET料号」映射，写回匹配服务的
     * {@code bm_ctoh_item_mapping} 表，提升后续匹配命中率。</p>
     *
     * @param mappings 映射数据
     * @return 操作结果
     */
    public Map<String, Object> writeMapping(Map<String, Object> mappings) {
        // P6 阶段实现
        throw new UnsupportedOperationException("BomServiceClient.writeMapping not implemented yet");
    }
}
