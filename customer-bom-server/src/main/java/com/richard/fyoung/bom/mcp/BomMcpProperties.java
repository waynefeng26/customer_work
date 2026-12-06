package com.richard.fyoung.bom.mcp;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * BOM MCP Server 配置。
 */
@Data
@ConfigurationProperties(prefix = "bom.mcp")
public class BomMcpProperties {
    /** 是否启用 MCP Server 端点。 */
    private boolean enabled = true;
    /** MCP Server 端点路径。 */
    private String endpoint = "/bom/mcp";
}
