package com.richard.fyoung.bom.domain.enums;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 所属部门（决定可用物料的料号段）。
 *
 * <p>注意 key 与料号前缀<b>不是</b>"按顺序对应"的：匹配服务约定
 * {@code 1 = 汽车电子 → 20 开头}、{@code 2 = 传统家电 → 10 开头}。
 * 枚举声明顺序即前端下拉顺序（先 10 后 20）。</p>
 */
public enum BomDept {

    /** key=2：传统家电，料号 10 开头 */
    TRADITIONAL("2", "10", "10-传统家电【电动工具、国内家电、海外家电等】"),
    /** key=1：汽车电子，料号 20 开头 */
    AUTOMOTIVE("1", "20", "20-汽车电子");

    /** 默认部门（沿用既有默认值 "2"） */
    public static final BomDept DEFAULT = TRADITIONAL;

    private final String key;
    private final String materialPrefix;
    private final String label;

    BomDept(String key, String materialPrefix, String label) {
        this.key = key;
        this.materialPrefix = materialPrefix;
        this.label = label;
    }

    /** 传给匹配服务 / 存入任务 options 的部门 key。 */
    public String key() {
        return key;
    }

    /** 物料编码前缀（"10" / "20"）。 */
    public String materialPrefix() {
        return materialPrefix;
    }

    /** 下拉展示文案。 */
    public String label() {
        return label;
    }

    public static List<BomDept> options() {
        return List.of(values());
    }

    public static Optional<BomDept> of(String key) {
        if (key == null) {
            return Optional.empty();
        }
        String k = key.trim();
        return Arrays.stream(values()).filter(d -> d.key.equals(k)).findFirst();
    }

    /** 未知 key 抛 {@link IllegalArgumentException}（由 Controller 转为参数错误）。 */
    public static BomDept require(String key) {
        return of(key).orElseThrow(() -> new IllegalArgumentException("所属部门不合法: " + key));
    }

    /** 容错读取：空或未知回落默认部门（用于解析历史任务 options）。 */
    public static BomDept ofOrDefault(String key) {
        return of(key).orElse(DEFAULT);
    }
}
