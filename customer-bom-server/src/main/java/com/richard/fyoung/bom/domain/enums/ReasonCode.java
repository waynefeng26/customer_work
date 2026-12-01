package com.richard.fyoung.bom.domain.enums;

/**
 * 匹配原因码枚举（P1~P5 全部原因码收敛）。
 * <p>每个原因码关联一个默认风险等级，统一分级引擎以最严重的为准。</p>
 */
public enum ReasonCode {

    // === L1~3 确定性匹配 ===
    R_MAPPING("编码映射命中", RiskLevel.GREEN),
    R_MPN("MPN 匹配命中", RiskLevel.GREEN),
    R_AVL("AVL 匹配命中", RiskLevel.GREEN),
    UNMATCHED_L123("L1~3 均未命中", RiskLevel.GRAY),

    // === L0 历史 ===
    R_HIST("历史确认：客户物料编码命中", RiskLevel.GREEN),
    R_HIST_MPN("历史确认：MPN 命中", RiskLevel.GREEN),
    R_HIST_DESC("历史确认：描述匹配", RiskLevel.YELLOW),

    // === L4 参数 ===
    R_PARAM_FULL("参数匹配：硬约束全一致", RiskLevel.YELLOW),
    R_PARAM_PARTIAL("参数匹配：软约束有不一致", RiskLevel.ORANGE),
    R_PARAM_MISSING_HARD("参数匹配：缺少硬约束属性", RiskLevel.ORANGE),
    R_PARAM_CLOSE("参数匹配：等价组得分接近", RiskLevel.ORANGE),

    // === P5 交叉校验 ===
    R_CROSS_PASS("交叉校验通过", RiskLevel.GREEN),
    R_CROSS_WARN("交叉校验：软属性偏差", RiskLevel.ORANGE),
    R_CROSS_FAIL("交叉校验：硬属性冲突", RiskLevel.RED),
    R_CROSS_NO_PROFILE("交叉校验：无 L4 配置，跳过", RiskLevel.GREEN),
    R_CROSS_NOT_COMPONENT("交叉校验：非元器件，跳过", RiskLevel.GREEN),

    // === P5 MPN ===
    R_MPN_NORM_SUFFIX("MPN 后缀已清理", RiskLevel.GREEN),
    R_MPN_NORM_MFR("制造商别名已归一", RiskLevel.GREEN),

    // === 通用 ===
    R_NO_MATCH("全级别均未命中", RiskLevel.GRAY);

    private final String description;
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
