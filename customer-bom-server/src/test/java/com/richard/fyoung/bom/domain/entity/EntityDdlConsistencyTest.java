package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Entity 字段与 Flyway DDL 列的一致性校验：字段名驼峰转下划线后必须与建表列完全相同。
 * 防止改了表忘改 Entity（或反过来）——这种漂移只会在运行时以"列不存在/字段为 null"的形式出现。
 */
class EntityDdlConsistencyTest {

    private static final Pattern CREATE_TABLE =
        Pattern.compile("CREATE TABLE\\s+(\\w+)\\s*\\((.*?)\\)\\s*ENGINE=", Pattern.DOTALL);

    private static final List<Class<?>> ENTITIES = List.of(
        BomFileDO.class, BomJobDO.class, BomTaskDO.class, BomParamExtractionDO.class,
        BomMatchCandidateDO.class, BomMatchResultDO.class, BomReviewDO.class, BomReviewLineDO.class,
        BomMatchHistoryDO.class, BomColumnProfileDO.class, BomLlmCallDO.class);

    @Test
    void entityFields_matchDdlColumns() throws IOException {
        Map<String, Set<String>> ddl = ddlColumns("db/migration/V1__init_agent_core_tables.sql");
        // V3, V5, V7 通过 ALTER TABLE 给 bom_match_result 加了列
        addAlterTableColumns(ddl, "db/migration/V3__match_result_customer_fields.sql");
        addAlterTableColumns(ddl, "db/migration/V5__enhancement_layer.sql");
        addAlterTableColumns(ddl, "db/migration/V7__review_output.sql");
        addAlterTableColumns(ddl, "db/migration/V8__job_session_id.sql");
        addAlterTableColumns(ddl, "db/migration/V9__job_failure_resume.sql");
        assertEquals(ddl.size(), ENTITIES.size(), "V1 每张表都应有对应 Entity");

        for (Class<?> entity : ENTITIES) {
            TableName tn = entity.getAnnotation(TableName.class);
            assertNotNull(tn, entity.getSimpleName() + " 缺少 @TableName");
            Set<String> expected = ddl.get(tn.value());
            assertNotNull(expected, "DDL 中找不到表 " + tn.value());

            Set<String> actual = new TreeSet<>();
            for (Field f : entity.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) {
                    actual.add(toSnake(f.getName()));
                }
            }
            assertEquals(expected, actual, entity.getSimpleName() + " 字段与表 " + tn.value() + " 的列不一致");
        }
    }

    private static final Pattern ALTER_ADD_COL =
        Pattern.compile("ADD COLUMN\\s+(\\w+)\\s+", Pattern.CASE_INSENSITIVE);

    private static void addAlterTableColumns(Map<String, Set<String>> ddl, String script) throws IOException {
        String sql = readResource(script);
        Pattern alterTable = Pattern.compile("ALTER TABLE\\s+(\\w+)", Pattern.CASE_INSENSITIVE);
        for (String stmt : sql.split(";")) {
            java.util.regex.Matcher atm = alterTable.matcher(stmt);
            if (atm.find()) {
                String tableName = atm.group(1);
                Set<String> cols = ddl.get(tableName);
                if (cols != null) {
                    java.util.regex.Matcher colm = ALTER_ADD_COL.matcher(stmt);
                    while (colm.find()) {
                        cols.add(colm.group(1));
                    }
                }
            }
        }
    }

    private static String toSnake(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase();
    }

    private static String readResource(String path) throws IOException {
        try (InputStream in = EntityDdlConsistencyTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "找不到资源: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, Set<String>> ddlColumns(String path) throws IOException {
        String sql = readResource(path);
        Map<String, Set<String>> result = new LinkedHashMap<>();
        Matcher m = CREATE_TABLE.matcher(sql);
        while (m.find()) {
            Set<String> cols = new TreeSet<>();
            for (String line : m.group(2).split("\\R")) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("UNIQUE") || t.startsWith("INDEX")
                    || t.startsWith("PRIMARY") || t.startsWith("KEY")) {
                    continue;
                }
                cols.add(Arrays.asList(t.split("\\s+")).get(0));
            }
            result.put(m.group(1), cols);
        }
        return result;
    }
}
