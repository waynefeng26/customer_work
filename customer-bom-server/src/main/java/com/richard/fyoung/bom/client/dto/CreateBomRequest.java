package com.richard.fyoung.bom.client.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 调用现有 BOM 匹配服务 {@code POST /bmcustomerbom/bmCustomerBom/add} 的请求体。
 * <p>字段对齐 {@code com.het.modules.oembom.entity.BmCustomerBom}。
 * Agent 在调用前需先将客户原始 Excel 转换为标准模板格式并上传到文件服务器获取 URL。</p>
 */
@Data
@Builder
public class CreateBomRequest {

    /** 新增时固定传空串（与 jeecg-boot 前端新增请求一致） */
    @Builder.Default
    private String id = "";

    /** 坐标文件路径，Agent 暂不使用，传空串 */
    @Builder.Default
    private String coordinatePath = "";

    /** 导入单号，由匹配服务生成，新增时传空串 */
    @Builder.Default
    private String importNo = "";

    /** 客户编码（对应 het_customer_info.customer_code） */
    private String custId;

    /** 项目编号 */
    private String projectNo;

    /** 客户版本号 */
    private String custVersionNo;

    /**
     * 已上传到文件服务器的 Excel URL。
     * <p>匹配服务通过此 URL 读取文件，不走 multipart 上传。</p>
     */
    private String importFilePath;

    /**
     * 转换模板 ID。
     * <p>匹配服务只维护了一套标准模板，Agent 在调用前需将客户 BOM 转换为该模板格式。
     * 默认值在 {@code BomProperties.transformTemplateId} 中配置。</p>
     */
    private String transformTemplateId;

    /**
     * 所属部门代码。
     * <ul>
     *   <li>{@code "1"} → 汽车电子事业部（物料前缀 20）</li>
     *   <li>其他值 → 其他 BG（物料前缀 10）</li>
     * </ul>
     */
    private String dept;

    /**
     * 合并位号策略。
     * <ul>
     *   <li>{@code "1"} → 按客户料号/描述合并位号</li>
     *   <li>{@code "2"} → 在 1 的基础上加物料等级分组</li>
     * </ul>
     */
    private String mergeTags;

    /** 物料状态过滤，逗号分隔（如 "AA,AT"），空=不过滤 */
    private String materialStatus;

    /** 是否过滤客户供料（"1"=过滤 1030/2030 开头物料） */
    private String isCustomerSupply;

    /** 是否过滤 LOA 专料（"1"=过滤带 LOA 标识的物料） */
    private String loaIdentification;

    /** 是否强制匹配 AML 品牌（"1"=仅从 AML 表匹配，不走编码映射） */
    private String amlMatchBrand;

    /** 备注 */
    private String remarks;
}
