package com.richard.fyoung.bom.db;

import com.richard.fyoung.bom.config.BomTenantProperties;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Flyway 迁移脚本的静态约束校验（没有 MySQL 容器时也能在 CI 里守住项目编码规范）。
 * <ul>
 *   <li>每张表显式 {@code COLLATE utf8mb4_unicode_ci}；</li>
 *   <li>脚本里不出现库名前缀；</li>
 *   <li>除租户忽略表外，所有业务表必须有 {@code tenant_id} 列——否则租户行级拦截器改写的 SQL 会报列不存在；</li>
 *   <li>租户忽略表必须恰好等于 V2 的 L4 配置表，且这些表不得带 tenant_id。</li>
 * </ul>
 */
class MigrationScriptsTest {

    private static final Pattern CREATE_TABLE =
        Pattern.compile("CREATE TABLE\\s+(\\w+)\\s*\\((.*?)\\)\\s*ENGINE=", Pattern.DOTALL);

    private static final List<String> SCRIPTS = List.of(
        "db/migration/V1__init_agent_core_tables.sql",
        "db/migration/V2__l4_config_tables.sql",
        "db/migration/V6__material_category_tree.sql");

    @Test
    void everyTable_hasExplicitCollation_andNoSchemaPrefix() throws IOException {
        for (String script : SCRIPTS) {
            String sql = read(script);
            long createCount = Pattern.compile("CREATE TABLE").matcher(sql).results().count();
            long collateCount = Pattern.compile("COLLATE=utf8mb4_unicode_ci").matcher(sql).results().count();
            assertEquals(createCount, collateCount, script + " 存在未显式指定 COLLATE 的表");
            assertFalse(Pattern.compile("(?i)(CREATE TABLE|REFERENCES)\\s+\\w+\\.\\w+").matcher(sql).find(),
                script + " 不得带库名前缀");
            assertFalse(sql.toLowerCase().contains("customer_bom."), script + " 不得带库名前缀");
        }
    }

    @Test
    void businessTables_haveTenantId_andIgnoredTablesDoNot() throws IOException {
        Map<String, String> v1 = tables("db/migration/V1__init_agent_core_tables.sql");
        Map<String, String> v2 = tables("db/migration/V2__l4_config_tables.sql");
        Map<String, String> v6 = tables("db/migration/V6__material_category_tree.sql");
        List<String> ignored = new BomTenantProperties().getIgnoredTables();

        // V6 DROP TABLE bom_l4_hint → 从配置表中移除
        String v6Sql = read("db/migration/V6__material_category_tree.sql");
        Pattern dropPattern = Pattern.compile("DROP TABLE IF EXISTS (\\w+)");
        Matcher dropMatcher = dropPattern.matcher(v6Sql);
        java.util.Set<String> droppedTables = new java.util.HashSet<>();
        while (dropMatcher.find()) {
            droppedTables.add(dropMatcher.group(1));
        }

        // 有效配置表 = V2 建的表 - V6 删的表 + V6 新建的表
        Map<String, String> effectiveConfigTables = new LinkedHashMap<>(v2);
        droppedTables.forEach(effectiveConfigTables::remove);
        effectiveConfigTables.putAll(v6);

        v1.forEach((name, body) -> {
            assertTrue(body.contains("tenant_id"), "业务表缺少 tenant_id 列: " + name);
            assertFalse(ignored.contains(name), "业务表不应在租户忽略表里: " + name);
        });
        effectiveConfigTables.forEach((name, body) -> {
            assertFalse(body.contains("tenant_id"), "配置表不应带 tenant_id: " + name);
            assertTrue(ignored.contains(name), "配置表必须在租户忽略表里: " + name);
        });
        assertEquals(effectiveConfigTables.keySet().stream().sorted().toList(), ignored.stream().sorted().toList(),
            "租户忽略表必须恰好等于有效配置表（V2 - V6 DROP + V6 CREATE）");
    }

    @Test
    void tableInventory_matchesPlan() throws IOException {
        assertEquals(11, tables("db/migration/V1__init_agent_core_tables.sql").size());
        assertEquals(6, tables("db/migration/V2__l4_config_tables.sql").size());
        assertEquals(1, tables("db/migration/V6__material_category_tree.sql").size(),
            "V6 应新建 bom_material_category 一张表");
        assertFalse(tables("db/migration/V1__init_agent_core_tables.sql").keySet().stream()
            .anyMatch(n -> n.startsWith("bom_material_") || n.startsWith("material_")), "V1 不应存在物料镜像表");
    }

    private static Map<String, String> tables(String script) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher m = CREATE_TABLE.matcher(read(script));
        while (m.find()) {
            result.put(m.group(1), m.group(2));
        }
        return result;
    }

    private static String read(String path) throws IOException {
        try (InputStream in = MigrationScriptsTest.class.getClassLoader().getResourceAsStream(path)) {
            assertTrue(in != null, "找不到资源: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
