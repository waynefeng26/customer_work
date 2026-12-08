package com.richard.fyoung.bom.domain.dto;

import java.time.LocalDateTime;

/**
 * 项目信息（来自 jeecg-boot 库 {@code het_project_info}，只读）。
 *
 * @param id          主键
 * @param projectNo   项目编号
 * @param projectName 项目名称
 * @param projectType 项目类型
 * @param customerNo  客户编码（对应 {@code het_customer_info.customer_code}，多数历史项目为空）
 * @param pid         父项目 id
 * @param hasParent   是否父级项目
 * @param remark      备注
 * @param dataSource  数据来源
 * @param createTime  创建时间
 * @param updateTime  更新时间
 */
public record ProjectInfoVO(String id,
                            String projectNo,
                            String projectName,
                            String projectType,
                            String customerNo,
                            String pid,
                            String hasParent,
                            String remark,
                            String dataSource,
                            LocalDateTime createTime,
                            LocalDateTime updateTime) {
}
