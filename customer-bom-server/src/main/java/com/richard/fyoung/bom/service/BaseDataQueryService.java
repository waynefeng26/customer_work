package com.richard.fyoung.bom.service;

import com.richard.fyoung.bom.config.BomJeecgDataSourceProvider;
import com.richard.fyoung.bom.domain.dto.CustomerInfoVO;
import com.richard.fyoung.bom.domain.dto.PageResult;
import com.richard.fyoung.bom.domain.dto.ProjectInfoVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * jeecg-boot 库基础数据只读查询：客户信息 {@code het_customer_info}、项目信息 {@code het_project_info}。
 *
 * <p>走第二数据源（{@link BomJeecgDataSourceProvider}，惰性建连），与 BOM 自有主库隔离，
 * 因此这里直接用 {@link JdbcTemplate} 写 SQL，不经过主库的 MyBatis Mapper / 租户行过滤
 * （这两张表是全平台共享的基础数据，没有 {@code tenant_id}）。
 * 两张表都是 jeecg 软删除约定：{@code del_flag} 为 NULL 或 '0' 才算有效。</p>
 */
@Service
public class BaseDataQueryService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private static final String CUSTOMER_COLUMNS =
        "id, customer_code, customer_name, owning_bu, owning_group, group_abbreviation, rule_type, "
            + "customer_stage, customer_level, region, country, import_flag";

    private static final String PROJECT_COLUMNS =
        "id, project_no, project_name, project_type, customer_no, pid, has_parent, remark, data_source, "
            + "create_time, update_time";

    private static final String NOT_DELETED = "(del_flag IS NULL OR del_flag = '0')";

    private static final RowMapper<CustomerInfoVO> CUSTOMER_MAPPER = (rs, i) -> new CustomerInfoVO(
        rs.getString("id"),
        rs.getString("customer_code"),
        rs.getString("customer_name"),
        rs.getString("owning_bu"),
        rs.getString("owning_group"),
        rs.getString("group_abbreviation"),
        rs.getString("rule_type"),
        rs.getString("customer_stage"),
        rs.getString("customer_level"),
        rs.getString("region"),
        rs.getString("country"),
        rs.getString("import_flag"));

    private static final RowMapper<ProjectInfoVO> PROJECT_MAPPER = (rs, i) -> new ProjectInfoVO(
        rs.getString("id"),
        rs.getString("project_no"),
        rs.getString("project_name"),
        rs.getString("project_type"),
        rs.getString("customer_no"),
        rs.getString("pid"),
        rs.getString("has_parent"),
        rs.getString("remark"),
        rs.getString("data_source"),
        toLocalDateTime(rs.getTimestamp("create_time")),
        toLocalDateTime(rs.getTimestamp("update_time")));

    private final Supplier<JdbcTemplate> jdbc;

    @Autowired
    public BaseDataQueryService(BomJeecgDataSourceProvider provider) {
        this(provider::jdbcTemplate);
    }

    /** 测试入口：直接指定 JdbcTemplate 来源。 */
    BaseDataQueryService(Supplier<JdbcTemplate> jdbc) {
        this.jdbc = jdbc;
    }

    // ===================== 客户 =====================

    /**
     * 分页检索客户。
     *
     * @param keyword  模糊匹配客户编码 / 名称 / 所属集团 / 集团缩写，可空
     * @param ruleType 规则类型精确过滤（default / special），可空
     */
    public PageResult<CustomerInfoVO> pageCustomers(String keyword, String ruleType, int page, int size) {
        Where where = new Where().raw(NOT_DELETED)
            .anyLike(keyword, "customer_code", "customer_name", "owning_group", "group_abbreviation")
            .eq("rule_type", ruleType);
        return page("het_customer_info", CUSTOMER_COLUMNS, where, "customer_code, id", CUSTOMER_MAPPER, page, size);
    }

    /** 按客户编码查询单个客户。 */
    public Optional<CustomerInfoVO> getCustomer(String customerCode) {
        if (isBlank(customerCode)) {
            return Optional.empty();
        }
        List<CustomerInfoVO> rows = jdbc.get().query(
            "SELECT " + CUSTOMER_COLUMNS + " FROM het_customer_info WHERE customer_code = ? AND " + NOT_DELETED
                + " LIMIT 1",
            CUSTOMER_MAPPER, customerCode.trim());
        return rows.stream().findFirst();
    }

    // ===================== 项目 =====================

    /**
     * 分页检索项目。
     *
     * @param keyword     模糊匹配项目编号 / 项目名称，可空
     * @param customerNo  客户编码精确过滤，可空
     * @param projectType 项目类型精确过滤，可空
     */
    public PageResult<ProjectInfoVO> pageProjects(String keyword, String customerNo, String projectType,
                                                  int page, int size) {
        Where where = new Where().raw(NOT_DELETED)
            .anyLike(keyword, "project_no", "project_name")
            .eq("customer_no", customerNo)
            .eq("project_type", projectType);
        return page("het_project_info", PROJECT_COLUMNS, where, "create_time DESC, id", PROJECT_MAPPER, page, size);
    }

    /** 按项目编号查询（项目编号在库中没有唯一约束，可能返回多条）。 */
    public List<ProjectInfoVO> listProjectsByNo(String projectNo) {
        if (isBlank(projectNo)) {
            return List.of();
        }
        return jdbc.get().query(
            "SELECT " + PROJECT_COLUMNS + " FROM het_project_info WHERE project_no = ? AND " + NOT_DELETED
                + " ORDER BY create_time DESC, id",
            PROJECT_MAPPER, projectNo.trim());
    }

    // ===================== 内部 =====================

    private <T> PageResult<T> page(String table, String columns, Where where, String orderBy,
                                   RowMapper<T> mapper, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        JdbcTemplate template = jdbc.get();

        Long total = template.queryForObject(
            "SELECT COUNT(*) FROM " + table + " WHERE " + where.sql(), Long.class, where.args());
        long totalRows = total == null ? 0L : total;
        if (totalRows == 0L) {
            return new PageResult<>(List.of(), 0L, safePage, safeSize);
        }

        List<Object> args = new ArrayList<>(List.of(where.args()));
        args.add(safeSize);
        args.add((long) (safePage - 1) * safeSize);
        List<T> records = template.query(
            "SELECT " + columns + " FROM " + table + " WHERE " + where.sql()
                + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
            mapper, args.toArray());
        return new PageResult<>(records, totalRows, safePage, safeSize);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static LocalDateTime toLocalDateTime(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime();
    }

    /** 参数化 WHERE 构建器：列名只来自本类常量，用户输入一律走占位符。 */
    private static final class Where {
        private final StringBuilder sql = new StringBuilder();
        private final List<Object> args = new ArrayList<>();

        Where raw(String condition) {
            and().append(condition);
            return this;
        }

        Where eq(String column, String value) {
            if (!isBlank(value)) {
                and().append(column).append(" = ?");
                args.add(value.trim());
            }
            return this;
        }

        /** 多列 OR 模糊匹配；{@code %} {@code _} {@code \} 按字面量转义。 */
        Where anyLike(String keyword, String... columns) {
            if (isBlank(keyword)) {
                return this;
            }
            String pattern = "%" + escapeLike(keyword.trim()) + "%";
            StringBuilder group = new StringBuilder("(");
            for (int i = 0; i < columns.length; i++) {
                if (i > 0) {
                    group.append(" OR ");
                }
                group.append(columns[i]).append(" LIKE ?");
                args.add(pattern);
            }
            and().append(group).append(')');
            return this;
        }

        private StringBuilder and() {
            if (!sql.isEmpty()) {
                sql.append(" AND ");
            }
            return sql;
        }

        String sql() {
            return sql.toString();
        }

        Object[] args() {
            return args.toArray();
        }

        private static String escapeLike(String s) {
            return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        }
    }
}
