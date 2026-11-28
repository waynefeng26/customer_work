package com.richard.fyoung.bom.db;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 在 H2 的 MySQL 兼容模式下真正执行迁移脚本，抓语法错误（括号/逗号/关键字）。
 * H2 不等于 MySQL：这只能证明脚本结构可执行，字符集、JSON 细节等仍以真实 MySQL 8 为准。
 */
class MigrationH2SmokeTest {

    @Test
    void migrations_executeOnH2MysqlMode() throws Exception {
        try (Connection conn = DriverManager.getConnection(
            "jdbc:h2:mem:migsmoke;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "")) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/migration/V1__init_agent_core_tables.sql"));
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/migration/V2__l4_config_tables.sql"));

            try (ResultSet rs = conn.createStatement().executeQuery(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME LIKE 'bom\\_%'")) {
                rs.next();
                assertEquals(17, rs.getInt(1));
            }
        }
    }
}
