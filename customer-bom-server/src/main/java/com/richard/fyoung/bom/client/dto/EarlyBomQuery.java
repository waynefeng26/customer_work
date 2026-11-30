package com.richard.fyoung.bom.client.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 查询 BOM 匹配结果的参数，对齐 {@code GET /bom/bmHetEarlyBom/list}。
 * <p>匹配服务的 BmHetEarlyBomController.queryPageList 需要 custNo + importNo 才能返回数据。</p>
 */
@Data
@Builder
public class EarlyBomQuery {

    /** 客户编码（必填） */
    private String custNo;

    /** 导入批次号（必填，从 BomStatusResponse.importNo 获取） */
    private String importNo;

    /** 项目编号（可选） */
    private String projectNo;

    /** 主料标识过滤：MAIN / ALT（可选） */
    private String major;

    /**
     * 匹配状态过滤（可选）。
     * <ul>
     *   <li>{@code 0} → 未匹配行</li>
     *   <li>{@code 1} → 已匹配行</li>
     *   <li>{@code null} → 全部</li>
     * </ul>
     */
    private Integer status;

    /** 页码，默认 1 */
    @Builder.Default
    private int pageNo = 1;

    /** 每页数量，默认 1000（一次性拉全量） */
    @Builder.Default
    private int pageSize = 1000;
}
