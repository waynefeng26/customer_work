package com.richard.fyoung.bom.service;

import com.richard.fyoung.bom.domain.dto.CustomerInfoVO;
import com.richard.fyoung.bom.domain.dto.PageResult;
import com.richard.fyoung.bom.domain.dto.ProjectInfoVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 用 H2(MySQL 模式) 建同构表，验证 SQL 拼装、软删除过滤、分页与 LIKE 转义。 */
class BaseDataQueryServiceTest {

    private JdbcTemplate jdbc;
    private BaseDataQueryService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
            "jdbc:h2:mem:basedata-" + UUID.randomUUID() + ";MODE=MYSQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE het_customer_info (id VARCHAR(36) PRIMARY KEY, owning_bu VARCHAR(128), "
            + "customer_code VARCHAR(64), owning_group VARCHAR(64), customer_name VARCHAR(256), "
            + "customer_stage VARCHAR(16), customer_level VARCHAR(16), region VARCHAR(16), country VARCHAR(32), "
            + "import_flag VARCHAR(4), group_abbreviation VARCHAR(32), del_flag VARCHAR(4) DEFAULT '0', "
            + "rule_type VARCHAR(32) DEFAULT 'default')");
        jdbc.execute("CREATE TABLE het_project_info (id VARCHAR(36) PRIMARY KEY, project_no VARCHAR(64), "
            + "project_name VARCHAR(328), data_source VARCHAR(32), del_flag VARCHAR(4) DEFAULT '0', "
            + "create_time TIMESTAMP, update_time TIMESTAMP, remark VARCHAR(128), pid VARCHAR(36), "
            + "has_parent VARCHAR(32), project_type VARCHAR(64), customer_no VARCHAR(128))");

        customer("1", "500001", "TCL空调", "TCL", "G0007", "default", "0");
        customer("2", "500002", "TCL实业", "TCL", "G0007", "default", "0");
        customer("3", "600001", "海尔100%定制", "海尔", "G0010", "special", "0");
        customer("4", "500009", "已删除客户", "TCL", "G0007", "default", "1");

        project("p1", "201-A1", "变频空调室外板", "500001", "2026-01-01 00:00:00", "0");
        project("p2", "201-A2", "变频空调室内板", "500001", "2026-02-01 00:00:00", "0");
        project("p3", "201-A3", "洗衣机主控", null, "2026-03-01 00:00:00", "0");
        project("p4", "201-A4", "已删除项目", null, "2026-04-01 00:00:00", "1");

        service = new BaseDataQueryService(() -> jdbc);
    }

    @Test
    void customersExcludeSoftDeletedAndSortByCode() {
        PageResult<CustomerInfoVO> r = service.pageCustomers(null, null, 1, 20);

        assertThat(r.total()).isEqualTo(3);
        assertThat(r.records()).extracting(CustomerInfoVO::customerCode)
            .containsExactly("500001", "500002", "600001");
    }

    @Test
    void customerKeywordMatchesNameGroupAndAbbreviation() {
        assertThat(service.pageCustomers("TCL", null, 1, 20).total()).isEqualTo(2);
        assertThat(service.pageCustomers("G0010", null, 1, 20).records())
            .extracting(CustomerInfoVO::customerCode).containsExactly("600001");
    }

    @Test
    void customerRuleTypeFilter() {
        PageResult<CustomerInfoVO> r = service.pageCustomers(null, "special", 1, 20);

        assertThat(r.records()).extracting(CustomerInfoVO::customerCode).containsExactly("600001");
        assertThat(r.records().get(0).ruleType()).isEqualTo("special");
    }

    @Test
    void likeWildcardsAreTreatedAsLiterals() {
        // "100%" 里的 % 必须按字面量匹配，而不是通配
        assertThat(service.pageCustomers("100%", null, 1, 20).records())
            .extracting(CustomerInfoVO::customerCode).containsExactly("600001");
        assertThat(service.pageCustomers("%", null, 1, 20).total()).isEqualTo(1);
        assertThat(service.pageCustomers("_", null, 1, 20).total()).isZero();
    }

    @Test
    void customerPagingAndSizeCap() {
        PageResult<CustomerInfoVO> p2 = service.pageCustomers(null, null, 2, 2);
        assertThat(p2.total()).isEqualTo(3);
        assertThat(p2.records()).extracting(CustomerInfoVO::customerCode).containsExactly("600001");

        assertThat(service.pageCustomers(null, null, 0, 100000).size())
            .isEqualTo(BaseDataQueryService.MAX_PAGE_SIZE);
        assertThat(service.pageCustomers(null, null, 1, 0).size())
            .isEqualTo(BaseDataQueryService.DEFAULT_PAGE_SIZE);
    }

    @Test
    void getCustomerByCode() {
        assertThat(service.getCustomer(" 500001 ")).get().extracting(CustomerInfoVO::customerName)
            .isEqualTo("TCL空调");
        assertThat(service.getCustomer("500009")).isEmpty();
        assertThat(service.getCustomer("nope")).isEmpty();
        assertThat(service.getCustomer(" ")).isEmpty();
    }

    @Test
    void projectsExcludeSoftDeletedAndSortByCreateTimeDesc() {
        PageResult<ProjectInfoVO> r = service.pageProjects(null, null, null, 1, 20);

        assertThat(r.total()).isEqualTo(3);
        assertThat(r.records()).extracting(ProjectInfoVO::projectNo)
            .containsExactly("201-A3", "201-A2", "201-A1");
        assertThat(r.records().get(0).createTime()).isNotNull();
    }

    @Test
    void projectFilters() {
        assertThat(service.pageProjects("室内", null, null, 1, 20).records())
            .extracting(ProjectInfoVO::projectNo).containsExactly("201-A2");
        assertThat(service.pageProjects(null, "500001", null, 1, 20).total()).isEqualTo(2);
        assertThat(service.pageProjects("201-A3", "500001", null, 1, 20).total()).isZero();
    }

    @Test
    void listProjectsByNo() {
        assertThat(service.listProjectsByNo("201-A1")).hasSize(1);
        assertThat(service.listProjectsByNo("201-A4")).isEmpty();
        assertThat(service.listProjectsByNo(null)).isEmpty();
    }

    private void customer(String id, String code, String name, String group, String abbr,
                          String ruleType, String delFlag) {
        jdbc.update("INSERT INTO het_customer_info (id, customer_code, customer_name, owning_group, "
                + "group_abbreviation, rule_type, del_flag) VALUES (?,?,?,?,?,?,?)",
            id, code, name, group, abbr, ruleType, delFlag);
    }

    private void project(String id, String no, String name, String customerNo, String createTime, String delFlag) {
        jdbc.update("INSERT INTO het_project_info (id, project_no, project_name, customer_no, create_time, del_flag) "
            + "VALUES (?,?,?,?,?,?)", id, no, name, customerNo, createTime, delFlag);
    }
}
