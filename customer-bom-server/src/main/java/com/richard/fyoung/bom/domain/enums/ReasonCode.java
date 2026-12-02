package com.richard.fyoung.bom.domain.enums;

/**
 * 匹配原因码枚举（P1~P5 全部原因码收敛）。
 * <p>每个原因码关联一个默认风险等级，统一分级引擎以最严重的为准。</p>
 */
public enum ReasonCode {

    // === L1~3 确定性匹配 ===
    /** 编码映射命中（L1） */
    R_MAPPING("编码映射命中", RiskLevel.GREEN),
    /** MPN 匹配命中（L2） */
    R_MPN("MPN 匹配命中", RiskLevel.GREEN),
    /** AVL 匹配命中（L3） */
    R_AVL("AVL 匹配命中", RiskLevel.GREEN),
    /** L1~L3 均未命中，待后续增强 */
    UNMATCHED_L123("L1~3 均未命中", RiskLevel.GRAY),

    // === L0 历史 ===
    /** 历史确认：客户物料编码精确命中 */
    R_HIST("历史确认：客户物料编码命中", RiskLevel.GREEN),
    /** 历史确认：MPN 命中 */
    R_HIST_MPN("历史确认：MPN 命中", RiskLevel.GREEN),
    /** 历史确认：仅描述（描述+封装哈希）命中，置信度较低 */
    R_HIST_DESC("历史确认：描述匹配", RiskLevel.YELLOW),

    // === L4 参数 ===
    /** 参数匹配：硬约束全部一致 */
    R_PARAM_FULL("参数匹配：硬约束全一致", RiskLevel.YELLOW),
    /** 参数匹配：硬约束一致，但软约束存在不一致 */
    R_PARAM_PARTIAL("参数匹配：软约束有不一致", RiskLevel.ORANGE),
    /** 参数匹配：客户侧缺少硬约束属性，无法完整比对 */
    R_PARAM_MISSING_HARD("参数匹配：缺少硬约束属性", RiskLevel.ORANGE),
    /** 参数匹配：多个等价组得分接近，需人工判断 */
    R_PARAM_CLOSE("参数匹配：等价组得分接近", RiskLevel.ORANGE),

    // === P5 交叉校验 ===
    /** 交叉校验通过 */
    R_CROSS_PASS("交叉校验通过", RiskLevel.GREEN),
    /** 交叉校验：软属性存在偏差 */
    R_CROSS_WARN("交叉校验：软属性偏差", RiskLevel.ORANGE),
    /** 交叉校验：硬属性冲突 */
    R_CROSS_FAIL("交叉校验：硬属性冲突", RiskLevel.RED),
    /** 交叉校验跳过：该 L4 无匹配策略配置 */
    R_CROSS_NO_PROFILE("交叉校验：无 L4 配置，跳过", RiskLevel.GREEN),
    /** 交叉校验跳过：物料不是元器件 */
    R_CROSS_NOT_COMPONENT("交叉校验：非元器件，跳过", RiskLevel.GREEN),

    // === P5 MPN ===
    /** MPN 归一化：已清理包装/后缀 */
    R_MPN_NORM_SUFFIX("MPN 后缀已清理", RiskLevel.GREEN),
    /** MPN 归一化：制造商别名已归一为标准名称 */
    R_MPN_NORM_MFR("制造商别名已归一", RiskLevel.GREEN),

    // === 通用 ===
    /** 全部级别均未命中 */
    R_NO_MATCH("全级别均未命中", RiskLevel.GRAY);

    /** 原因码中文描述 */
    private final String description;
    /** 该原因码对应的默认风险等级 */
    private final RiskLevel defaultRisk;

    ReasonCode(String description, RiskLevel defaultRisk) {
        this.description = description;
        this.defaultRisk = defaultRisk;
    }

    /** 返回原因码字符串（即枚举名） */
    public String code() {
        return name();
    }

    public String getDescription() {
        return description;
    }

    public RiskLevel getDefaultRisk() {
        return defaultRisk;
    }

    /** 安全解析：未知码返回 null */
    public static ReasonCode fromCode(String code) {
        if (code == null) return null;
        try {
            return valueOf(code);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
