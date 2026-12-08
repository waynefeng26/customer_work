package com.richard.fyoung.bom.domain.dto;

import com.richard.fyoung.bom.domain.enums.BomDept;
import com.richard.fyoung.bom.domain.enums.MaterialStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 创建转换任务请求，对应"新建任务"表单。
 *
 * <p>基础信息：客户编号*、项目编号、客户版本号、上传客户 BOM 清单*（fileUuid）、备注；
 * 过滤条件（{@link JobOptions}）：物料状态*、合并位号*、所属部门*、过滤客供料*、
 * 过滤客户专用料标识*、AVL 匹配需要匹配品牌*。</p>
 */
@Data
public class CreateJobRequest {

    /** 已上传文件的 UUID（POST /api/bom/files 返回） */
    @NotBlank(message = "请上传客户 BOM 清单")
    private String fileUuid;

    /** 客户编号（het_customer_info.customer_code） */
    @NotBlank(message = "请选择客户编号")
    @Size(max = 64, message = "客户编号过长")
    private String customerCode;

    /** 项目编号（het_project_info.project_no），可选 */
    @Size(max = 64, message = "项目编号过长")
    private String projectNo;

    /** 客户版本号，可选 */
    @Size(max = 64, message = "客户版本号过长")
    private String custVersionNo;

    /** 备注，可选 */
    @Size(max = 500, message = "备注不能超过 500 字")
    private String remark;

    @Pattern(regexp = "OEM|ODM", message = "BOM 类型只能是 OEM 或 ODM")
    private String bomType = "OEM";

    @NotNull(message = "缺少过滤条件")
    @Valid
    private JobOptions options;

    /**
     * 过滤条件。布尔项在表单里是"是/否"下拉，对应 true/false。
     */
    @Data
    public static class JobOptions {

        /** 所属部门 key：2=10-传统家电，1=20-汽车电子（见 {@link BomDept}） */
        @NotBlank(message = "请选择所属部门")
        @Pattern(regexp = "[12]", message = "所属部门不合法")
        private String dept = BomDept.DEFAULT.key();

        /** 物料状态，多选：CA=试产 / AP=批量 / YF=研发 / NA=测试；中文名同样接受（见 {@link MaterialStatus}） */
        @NotEmpty(message = "请选择物料状态")
        private List<String> materialStatus = MaterialStatus.DEFAULTS.stream().map(MaterialStatus::code).toList();

        /** 合并位号：0 否 / 1 是 / 2 是但物料等级不同的不合并 */
        @NotNull(message = "请选择是否合并位号")
        @Min(value = 0, message = "合并位号取值不合法")
        @Max(value = 2, message = "合并位号取值不合法")
        private Integer mergeTags = 1;

        /** 过滤客供料（1030/2030 开头的料号） */
        @NotNull(message = "请选择是否过滤客供料")
        private Boolean excludeCustomerSupply = true;

        /** 过滤客户专用料标识（LOA） */
        @NotNull(message = "请选择是否过滤客户专用料标识")
        private Boolean excludeLoa = true;

        /** AVL 匹配是否需要匹配品牌 */
        @NotNull(message = "请选择 AVL 匹配是否需要匹配品牌")
        private Boolean amlMatchBrand = false;

        private boolean enableParamMatch = true;
        private boolean enableCrossCheck = true;
    }

    /**
     * 校验并规范化为落库用的任务参数：物料状态统一成编码并去重，空白字符串置空。
     *
     * @throws IllegalArgumentException 物料状态或部门取值不合法（消息可直接展示给用户）
     */
    public JobOptionsSnapshot toSnapshot() {
        JobOptions o = options;
        List<String> statuses = o.getMaterialStatus().stream()
            .map(s -> MaterialStatus.require(s).code())
            .distinct()
            .toList();
        return JobOptionsSnapshot.builder()
            .dept(BomDept.require(o.getDept()).key())
            .materialStatus(statuses)
            .mergeTags(o.getMergeTags())
            .excludeCustomerSupply(o.getExcludeCustomerSupply())
            .excludeLoa(o.getExcludeLoa())
            .amlMatchBrand(o.getAmlMatchBrand())
            .enableParamMatch(o.isEnableParamMatch())
            .enableCrossCheck(o.isEnableCrossCheck())
            .custVersionNo(blankToNull(custVersionNo))
            .remark(blankToNull(remark))
            .build();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
