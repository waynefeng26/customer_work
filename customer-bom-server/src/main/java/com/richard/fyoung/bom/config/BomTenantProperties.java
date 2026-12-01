package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * BOM 服务的多租户配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "bom.tenant")
public class BomTenantProperties {

    /** 是否启用租户行级过滤 */
    private boolean enabled = true;

    /** 租户列名 */
    private String columnName = "tenant_id";

    /**
     * BOM 服务特有的租户忽略表。
     * <p>只有 L4 配置表（全平台共享的物料域知识，无 tenant_id 列）。
     * 不再包含物料镜像表（确定性匹配委托现有服务）。其余 Agent 自有业务表一律带 tenant_id 参与过滤。</p>
     */
    private List<String> ignoredTables = List.of(
        "bom_l4_match_profile",
        "bom_material_category",
        "bom_attr_unit_pair",
        "bom_value_alias",
        "bom_mpn_suffix_rule",
        "bom_mfr_alias"
    );
}
