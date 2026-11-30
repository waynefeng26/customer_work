package com.richard.fyoung.bom.client.dto;

import lombok.Data;

import java.util.List;

/**
 * BOM 匹配服务 {@code GET /bom/bmHetEarlyBom/list} 的分页响应。
 * <p>对齐 JeecgBoot 的 {@code Result<IPage<BmHetEarlyBom>>} 结构：
 * {@code { success, result: { records, total, size, current, pages } }}。</p>
 */
@Data
public class EarlyBomPageResponse {

    private boolean success;
    private int code;
    private String message;
    private PageData result;

    @Data
    public static class PageData {
        private List<EarlyBomRow> records;
        private long total;
        private long size;
        private long current;
        private long pages;
    }

    /**
     * 单行早期 BOM 匹配结果，对齐 {@code bm_het_early_bom} 表字段。
     */
    @Data
    public static class EarlyBomRow {
        /** 行唯一标识 */
        private String id;

        /** 编号（导入顺序号） */
        private Integer generateNum;

        // ---- 客户侧信息 ----
        /** 客户物料编码 */
        private String custMaterialNo;

        /** 客户物料名称 */
        private String custMaterialType;

        /** 规格/描述 */
        private String description;

        /** 封装 */
        private String wrapper;

        /** 位号 */
        private String tagNum;

        /** 数量 */
        private Double num;

        /** 单位 */
        private String unit;

        /** 客供制造商名称 */
        private String mpnMaterialNoA;

        /** 客供制造商物料编码（MPN） */
        private String mpnA;

        // ---- HET 匹配结果 ----
        /** HET 物料编码（已匹配时有值） */
        private String hetMaterialNo;

        /** HET 物料名称 */
        private String materialName;

        /** HET 物料短描述 */
        private String brandSpecifications;

        /** HET 制造商名称 */
        private String manufacturerName;

        /** HET 制造商物料编码（MPN） */
        private String hetMpn;

        /** 生命周期状态 */
        private String lifeCycleState;

        /** 优选标识 */
        private String preferredIdentification;

        /** 制造商 AVL 等级 */
        private String manufacturerAvlRating;

        // ---- 状态与分类 ----
        /**
         * 主料标识。
         * <ul>
         *   <li>{@code "MAIN"} → 主料</li>
         *   <li>{@code "ALT"} → 替代料</li>
         * </ul>
         */
        private String major;

        /**
         * 匹配状态。
         * <ul>
         *   <li>{@code 0} → 未匹配</li>
         *   <li>{@code 1} → 已匹配</li>
         * </ul>
         */
        private Integer status;

        /**
         * 备注（含匹配来源标识）。
         * <p>如 {@code "AML"} 表示来自 AVL 匹配。</p>
         */
        private String remarks;

        /** 物料等级（A/B/CCRTL/...） */
        private String materialRank;

        /** 客户编码 */
        private String custNo;

        /** 项目编号 */
        private String projectNo;

        /** 导入批次号 */
        private String importNo;

        /** 客户 BOM 主表 ID */
        private String customerBomId;

        /** 客户 BOM 行 ID */
        private String customerBomRowId;
    }
}
