package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** MPN 包装/后缀规则（bom_mpn_suffix_rule）。 */
@Data
@TableName("bom_mpn_suffix_rule")
public class BomMpnSuffixRuleDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 制造商代码，null 表示通用规则 */
    private String manufacturerCode;

    /** 匹配后缀的正则 */
    private String suffixRegex;

    /** 备注 */
    private String note;
}
