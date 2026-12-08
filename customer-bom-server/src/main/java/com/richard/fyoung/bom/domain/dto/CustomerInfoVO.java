package com.richard.fyoung.bom.domain.dto;

/**
 * 客户信息（来自 jeecg-boot 库 {@code het_customer_info}，只读）。
 *
 * @param id                主键
 * @param customerCode      客户编码（唯一）
 * @param customerName      客户名称
 * @param owningBu          客户所属 BU
 * @param owningGroup       所属集团
 * @param groupAbbreviation 集团/公司缩写（默认型客户按它归并同集团客户）
 * @param ruleType          规则类型：default（默认型）/ special（特殊型）
 * @param customerStage     客户阶段
 * @param customerLevel     客户级别
 * @param region            客户所在区域
 * @param country           客户所在国家/地区
 * @param importFlag        是否已引入
 */
public record CustomerInfoVO(String id,
                             String customerCode,
                             String customerName,
                             String owningBu,
                             String owningGroup,
                             String groupAbbreviation,
                             String ruleType,
                             String customerStage,
                             String customerLevel,
                             String region,
                             String country,
                             String importFlag) {
}
