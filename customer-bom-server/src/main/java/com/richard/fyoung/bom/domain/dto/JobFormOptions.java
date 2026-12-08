package com.richard.fyoung.bom.domain.dto;

import com.richard.fyoung.bom.domain.enums.BomDept;
import com.richard.fyoung.bom.domain.enums.MaterialStatus;

import java.util.List;

/**
 * "新建任务"表单的下拉选项与默认值，前端据此渲染，避免在前端硬编码部门 key 与料号段的对应关系。
 *
 * @param depts            所属部门：value 即提交的 {@code options.dept}（2=10-传统家电，1=20-汽车电子）
 * @param materialStatuses 物料状态：value 即提交的编码（CA=试产，AP=批量，…）
 * @param defaults         表单默认值
 */
public record JobFormOptions(List<Option> depts,
                             List<Option> materialStatuses,
                             Defaults defaults) {

    public record Option(String value, String label) {
    }

    public record Defaults(String bomType,
                           String dept,
                           List<String> materialStatus,
                           int mergeTags,
                           boolean excludeCustomerSupply,
                           boolean excludeLoa,
                           boolean amlMatchBrand) {
    }

    public static JobFormOptions build() {
        JobOptionsSnapshot d = JobOptionsSnapshot.builder().build();
        return new JobFormOptions(
            BomDept.options().stream().map(x -> new Option(x.key(), x.label())).toList(),
            MaterialStatus.options().stream().map(x -> new Option(x.code(), x.label())).toList(),
            new Defaults("OEM", d.getDept(), d.getMaterialStatus(), d.getMergeTags(),
                d.isExcludeCustomerSupply(), d.isExcludeLoa(), d.isAmlMatchBrand()));
    }
}
