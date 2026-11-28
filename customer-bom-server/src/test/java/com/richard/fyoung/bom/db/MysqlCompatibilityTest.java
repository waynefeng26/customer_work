package com.richard.fyoung.bom.db;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 对真实 MySQL 8 的兼容性测试（本机 docker compose 的 mysql：localhost:3306，root/root）。
 * <p>覆盖：Flyway 迁移真实执行、17 张表的排序规则、MyBatis-Plus 读写、JSON 列往返、
 * 租户行级过滤（隔离 + fail-closed）。MySQL 不可达时自动跳过（与 admin 的 JDBC 门控测试同一约定）。
 * 使用专用临时库 {@value #DB}，测试前后重建/删除，不碰开发库。</p>
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:mysql://localhost:3306/" + MysqlCompatibilityTest.DB
        + "?useUnicode=true&characterEncoding=utf-8&useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true",
    "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
    "spring.datasource.username=root",
    "spring.datasource.password=root",
    "spring.flyway.enabled=true"
})
@ActiveProfiles("test")
class MysqlCompatibilityTest {

    static final String DB = "customer_bom_it";
    private static final String ROOT_URL = "jdbc:mysql://localhost:3306/?useSSL=false&allowPublicKeyRetrieval=true";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    BomJobMapper jobMapper;
    @Autowired
    BomFileMapper fileMapper;

    @BeforeAll
    static void createDatabase() throws Exception {
        assumeTrue(reachable(), "MySQL 不可达（localhost:3306），跳过该测试");
        exec("DROP DATABASE IF EXISTS " + DB);
        exec("CREATE DATABASE " + DB + " DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
    }

    @AfterAll
    static void dropDatabase() throws Exception {
        if (reachable()) {
            exec("DROP DATABASE IF EXISTS " + DB);
        }
    }

    @Test
    void flyway_appliedBothMigrations_andAllTablesUseUnicodeCi() {
        Integer ok = jdbc.queryForObject(
            "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1 AND version IN ('1','2')", Integer.class);
        assertEquals(2, ok);

        List<Map<String, Object>> tables = jdbc.queryForList(
            "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME LIKE 'bom\\_%'", DB);
        assertEquals(17, tables.size());
        tables.forEach(t -> assertEquals("utf8mb4_unicode_ci", t.get("TABLE_COLLATION"), String.valueOf(t.get("TABLE_NAME"))));
    }

    @Test
    void tenantRowFilter_isolatesTenants_andJsonColumnsRoundTrip() {
        String uuid = "job-" + System.nanoTime();
        TenantContext.runWith("tenant-a", () -> {
            BomJobDO job = newJob(uuid);
            assertEquals(1, jobMapper.insert(job));
            assertNotNull(job.getId());
        });

        // 同租户可见，且 JSON 内容往返（MySQL 会规范化 JSON 文本，按语义比较）
        BomJobDO own = TenantContext.callWith("tenant-a",
            () -> jobMapper.selectOne(new LambdaQueryWrapper<BomJobDO>().eq(BomJobDO::getJobUuid, uuid)));
        assertNotNull(own);
        assertEquals("tenant-a", own.getTenantId(), "INSERT 应由拦截器/实体写入 tenant_id");
        assertTrue(own.getOptions().contains("\"dept\""));
        assertEquals("CREATED", own.getStatus());
        assertEquals(Boolean.FALSE, own.getExtResultSynced());
        assertNotNull(own.getCreatedAt());

        // 其它租户不可见
        BomJobDO other = TenantContext.callWith("tenant-b",
            () -> jobMapper.selectOne(new LambdaQueryWrapper<BomJobDO>().eq(BomJobDO::getJobUuid, uuid)));
        assertNull(other, "tenant-b 不应读到 tenant-a 的任务");
    }

    @Test
    void tenantRowFilter_failsClosed_withoutTenantContext() {
        TenantContext.clear();
        assertThrows(Exception.class, () -> jobMapper.selectList(new LambdaQueryWrapper<>()));
    }

    @Test
    void fileTable_insertAndSelect_workWithTenantColumn() {
        String uuid = "file-" + System.nanoTime();
        TenantContext.runWith("tenant-a", () -> {
            BomFileDO f = new BomFileDO();
            f.setFileUuid(uuid);
            f.setPurpose("SOURCE");
            f.setOriginalName("BOM-中文名.xlsx");
            f.setStoragePath("bom/" + uuid);
            f.setSizeBytes(1024L);
            f.setSha256("a".repeat(64));
            f.setUploadedBy("80024648");
            assertEquals(1, fileMapper.insert(f));
        });
        BomFileDO got = TenantContext.callWith("tenant-a",
            () -> fileMapper.selectOne(new LambdaQueryWrapper<BomFileDO>().eq(BomFileDO::getFileUuid, uuid)));
        assertNotNull(got);
        assertEquals("BOM-中文名.xlsx", got.getOriginalName(), "utf8mb4 中文往返");
    }

    private static BomJobDO newJob(String uuid) {
        BomJobDO job = new BomJobDO();
        job.setJobUuid(uuid);
        job.setOwnerId("80024648");
        job.setCustomerCode("C001");
        job.setBomType("OEM");
        job.setSourceFileId(1L);
        job.setOptions("{\"dept\":\"2\",\"materialStatus\":[\"AP\",\"CA\"]}");
        job.setStatus("CREATED");
        job.setProgress("{}");
        job.setStats("{}");
        job.setExtResultSynced(false);
        job.setCreatedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        return job;
    }

    private static boolean reachable() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("localhost", 3306), 1500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void exec(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(ROOT_URL, "root", "root");
             Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
