package com.richard.fyoung.bom.domain.dto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.dto.CreateBomRequest;
import com.richard.fyoung.bom.domain.enums.BomDept;
import com.richard.fyoung.bom.domain.enums.MaterialStatus;
import lombok.Builder;
import lombok.Value;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 任务参数（{@code bom_job.options}）的规范化视图。
 *
 * <p>写入端（REST 创建 / MCP 工具）统一落成 snake_case JSON（见 {@link #toMap()}），
 * 读取端（匹配流水线、L4 参数匹配）统一经 {@link #parse} 读取，避免各处各自猜键名与类型：
 * 此前 REST 写 camelCase、流水线读 snake_case，用户在表单里选的物料状态等参数实际没有生效。
 * {@link #parse} 同时兼容历史数据里的 camelCase 键、逗号分隔字符串与 "1"/"0" 形式的布尔值。</p>
 */
@Value
@Builder(toBuilder = true)
public class JobOptionsSnapshot {

    /** 所属部门 key（{@link BomDept#key()}） */
    @Builder.Default
    String dept = BomDept.DEFAULT.key();

    /** 物料状态编码（{@link MaterialStatus#code()}），去重、保持选择顺序 */
    @Builder.Default
    List<String> materialStatus = MaterialStatus.DEFAULTS.stream().map(MaterialStatus::code).toList();

    /** 合并位号：0 不合并 / 1 合并 / 2 合并但物料等级不同的不合并 */
    @Builder.Default
    int mergeTags = 1;

    /** 过滤客供料（1030/2030 开头） */
    @Builder.Default
    boolean excludeCustomerSupply = true;

    /** 过滤客户专用料（LOA 标识） */
    @Builder.Default
    boolean excludeLoa = true;

    /** AVL 匹配是否要求品牌一致 */
    @Builder.Default
    boolean amlMatchBrand = false;

    @Builder.Default
    boolean enableParamMatch = true;

    @Builder.Default
    boolean enableCrossCheck = true;

    /** 客户版本号 */
    String custVersionNo;

    /** 备注 */
    String remark;

    public BomDept deptEnum() {
        return BomDept.ofOrDefault(dept);
    }

    /** 逗号分隔的物料状态，匹配服务入参格式（如 "CA,AP"）。 */
    public String materialStatusCsv() {
        return String.join(",", materialStatus);
    }

    /** 落库用的 snake_case 键值（null 值不写）。 */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dept", dept);
        m.put("material_status", materialStatus);
        m.put("merge_tags", mergeTags);
        m.put("exclude_customer_supply", excludeCustomerSupply);
        m.put("exclude_loa", excludeLoa);
        m.put("aml_match_brand", amlMatchBrand);
        m.put("enable_param_match", enableParamMatch);
        m.put("enable_cross_check", enableCrossCheck);
        if (custVersionNo != null) {
            m.put("cust_version_no", custVersionNo);
        }
        if (remark != null) {
            m.put("remark", remark);
        }
        return m;
    }

    /** 按匹配服务（BmCustomerBom）的字段约定组装创建请求中与这些参数相关的部分。 */
    public CreateBomRequest.CreateBomRequestBuilder applyTo(CreateBomRequest.CreateBomRequestBuilder builder) {
        return builder
            .custVersionNo(custVersionNo)
            .dept(dept)
            .mergeTags(String.valueOf(mergeTags))
            .materialStatus(materialStatusCsv())
            .isCustomerSupply(flag(excludeCustomerSupply))
            .loaIdentification(flag(excludeLoa))
            .amlMatchBrand(flag(amlMatchBrand))
            .remarks(remark);
    }

    private static String flag(boolean b) {
        return b ? "1" : "0";
    }

    // ===================== 严格构建（MCP 工具入参） =====================

    /**
     * 由字符串入参严格构建：空白取默认值，非法值抛 {@link IllegalArgumentException}（消息面向用户）。
     * 供 MCP 工具使用——表单提交的值经 LLM 转成工具参数，类型不可靠，统一按字符串解析。
     *
     * @param materialStatus 逗号 / 分号 / 空白分隔的编码或中文名，如 "CA,AP"、"试产,批量"
     * @param booleans       依次为 excludeCustomerSupply、excludeLoa、amlMatchBrand，接受 1/0、true/false、是/否
     */
    public static JobOptionsSnapshot ofStrict(String dept, String materialStatus, String mergeTags,
                                              String excludeCustomerSupply, String excludeLoa,
                                              String amlMatchBrand, String custVersionNo, String remark) {
        JobOptionsSnapshot d = JobOptionsSnapshot.builder().build();
        List<String> statuses = d.materialStatus;
        if (materialStatus != null && !materialStatus.isBlank()) {
            statuses = Arrays.stream(materialStatus.split("[,，;；\\s]+"))
                .filter(s -> !s.isBlank())
                .map(s -> MaterialStatus.require(s).code())
                .distinct()
                .toList();
            if (statuses.isEmpty()) {
                statuses = d.materialStatus;
            }
        }
        int merge = d.mergeTags;
        if (mergeTags != null && !mergeTags.isBlank()) {
            try {
                merge = Integer.parseInt(mergeTags.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("合并位号取值不合法: " + mergeTags);
            }
            if (merge < 0 || merge > 2) {
                throw new IllegalArgumentException("合并位号取值不合法: " + mergeTags);
            }
        }
        return JobOptionsSnapshot.builder()
            .dept(dept == null || dept.isBlank() ? d.dept : BomDept.require(dept).key())
            .materialStatus(statuses)
            .mergeTags(merge)
            .excludeCustomerSupply(strictBool("过滤客供料", excludeCustomerSupply, d.excludeCustomerSupply))
            .excludeLoa(strictBool("过滤客户专用料标识", excludeLoa, d.excludeLoa))
            .amlMatchBrand(strictBool("AVL 匹配需要匹配品牌", amlMatchBrand, d.amlMatchBrand))
            .custVersionNo(blankToNull(custVersionNo))
            .remark(blankToNull(remark))
            .build();
    }

    private static boolean strictBool(String name, String v, boolean fallback) {
        if (v == null || v.isBlank()) {
            return fallback;
        }
        String s = v.trim();
        if (s.equals("1") || s.equalsIgnoreCase("true") || s.equals("是")) {
            return true;
        }
        if (s.equals("0") || s.equalsIgnoreCase("false") || s.equals("否")) {
            return false;
        }
        throw new IllegalArgumentException(name + "取值不合法: " + v);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    // ===================== 解析 =====================

    /**
     * 宽松解析 options JSON；空串 / 非法 JSON / 缺键一律回落默认值，保证老任务可继续运行。
     */
    public static JobOptionsSnapshot parse(String json, ObjectMapper objectMapper) {
        if (json == null || json.isBlank()) {
            return JobOptionsSnapshot.builder().build();
        }
        try {
            Map<String, Object> raw = objectMapper.readValue(json, new TypeReference<>() {});
            return fromMap(raw);
        } catch (Exception e) {
            return JobOptionsSnapshot.builder().build();
        }
    }

    public static JobOptionsSnapshot fromMap(Map<String, Object> raw) {
        JobOptionsSnapshot defaults = JobOptionsSnapshot.builder().build();
        if (raw == null) {
            return defaults;
        }
        return JobOptionsSnapshot.builder()
            .dept(BomDept.ofOrDefault(str(pick(raw, "dept"))).key())
            .materialStatus(statuses(pick(raw, "material_status", "materialStatus"), defaults.materialStatus))
            .mergeTags(mergeTags(pick(raw, "merge_tags", "mergeTags"), defaults.mergeTags))
            .excludeCustomerSupply(bool(pick(raw, "exclude_customer_supply", "excludeCustomerSupply"),
                defaults.excludeCustomerSupply))
            .excludeLoa(bool(pick(raw, "exclude_loa", "excludeLoa"), defaults.excludeLoa))
            .amlMatchBrand(bool(pick(raw, "aml_match_brand", "amlMatchBrand"), defaults.amlMatchBrand))
            .enableParamMatch(bool(pick(raw, "enable_param_match", "enableParamMatch"),
                defaults.enableParamMatch))
            .enableCrossCheck(bool(pick(raw, "enable_cross_check", "enableCrossCheck"),
                defaults.enableCrossCheck))
            .custVersionNo(str(pick(raw, "cust_version_no", "custVersionNo")))
            .remark(str(pick(raw, "remark")))
            .build();
    }

    private static Object pick(Map<String, Object> raw, String... keys) {
        for (String k : keys) {
            Object v = raw.get(k);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }

    private static boolean bool(Object v, boolean fallback) {
        if (v == null) {
            return fallback;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Number n) {
            return n.intValue() != 0;
        }
        String s = v.toString().trim();
        if (s.equals("1") || s.equalsIgnoreCase("true") || s.equals("是")) {
            return true;
        }
        if (s.equals("0") || s.equalsIgnoreCase("false") || s.equals("否")) {
            return false;
        }
        return fallback;
    }

    private static int mergeTags(Object v, int fallback) {
        if (v == null) {
            return fallback;
        }
        try {
            int n = v instanceof Number num ? num.intValue() : Integer.parseInt(v.toString().trim());
            return n >= 0 && n <= 2 ? n : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 接受 List 或逗号分隔字符串；无法识别的项丢弃，全部丢弃则回落默认。 */
    private static List<String> statuses(Object v, List<String> fallback) {
        if (v == null) {
            return fallback;
        }
        Collection<?> items = v instanceof Collection<?> c ? c : List.of(v.toString().split(","));
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (Object item : items) {
            if (item != null) {
                MaterialStatus.of(item.toString()).ifPresent(s -> codes.add(s.code()));
            }
        }
        return codes.isEmpty() ? fallback : new ArrayList<>(codes);
    }

    /** 调试输出用。 */
    @Override
    public String toString() {
        return toMap().entrySet().stream()
            .map(e -> e.getKey() + "=" + e.getValue())
            .collect(Collectors.joining(", ", "JobOptions{", "}"));
    }
}
