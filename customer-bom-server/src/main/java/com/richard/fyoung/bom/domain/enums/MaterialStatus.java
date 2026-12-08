package com.richard.fyoung.bom.domain.enums;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 可参与匹配的物料状态。其余状态（部分失效、采购失效、完全失效、完全停产等）不参与匹配。
 *
 * <p>枚举声明顺序即前端下拉顺序；"试产 / 批量"是最常用的两项，也是默认值。</p>
 */
public enum MaterialStatus {

    CA("CA", "试产"),
    AP("AP", "批量"),
    YF("YF", "研发"),
    NA("NA", "测试");

    /** 默认勾选：试产 + 批量 */
    public static final List<MaterialStatus> DEFAULTS = List.of(CA, AP);

    private final String code;
    private final String label;

    MaterialStatus(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public static List<MaterialStatus> options() {
        return List.of(values());
    }

    /** 同时接受编码（CA/AP/YF/NA，不区分大小写）和中文名（试产/批量/研发/测试）。 */
    public static Optional<MaterialStatus> of(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String v = value.trim();
        return Arrays.stream(values())
            .filter(s -> s.code.equalsIgnoreCase(v) || s.label.equals(v))
            .findFirst();
    }

    /** 未知值抛 {@link IllegalArgumentException}。 */
    public static MaterialStatus require(String value) {
        return of(value).orElseThrow(() -> new IllegalArgumentException("物料状态不合法: " + value));
    }
}
