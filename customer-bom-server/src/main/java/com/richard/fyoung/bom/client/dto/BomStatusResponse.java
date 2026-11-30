package com.richard.fyoung.bom.client.dto;

import lombok.Data;

/**
 * BOM 匹配服务 {@code GET /bmcustomerbom/bmCustomerBom/queryById} 的响应。
 * <p>用于轮询 BOM 转换状态，判断匹配服务是否已完成处理。</p>
 */
@Data
public class BomStatusResponse {

    /** 客户 BOM 主表 ID（由 add 接口返回） */
    private String id;

    /** 客户编码 */
    private String custId;

    /** 项目编号 */
    private String projectNo;

    /** 导入批次号（由匹配服务自动生成：客户编码_时间戳） */
    private String importNo;

    /**
     * 转换状态。
     * <ul>
     *   <li>{@code 1} → 转换中</li>
     *   <li>{@code 0} → 转换完成</li>
     *   <li>{@code 2} → 转换失败</li>
     * </ul>
     */
    private Integer transformHrtBom;

    /** 转换模板 ID */
    private String transformTemplateId;

    /** 导入文件路径 */
    private String importFilePath;

    /** 导入文件名 */
    private String importFileName;
}
