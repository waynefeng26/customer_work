package com.richard.fyoung.bom.api;

import com.richard.fyoung.bom.domain.dto.BomResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * BOM Agent 健康检查端点（对应设计文档 §11.3）。
 * <p>与 Actuator /actuator/health 互补：本端点返回业务级健康信息（数据库连通性等）。</p>
 */
@RestController
public class HealthController {

    private final DataSource dataSource;

    public HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping("/health")
    public BomResponse<Map<String, Object>> health() {
        Map<String, Object> db = checkDatabase();
        Map<String, Object> checks = new LinkedHashMap<>();
        checks.put("database", db);
        // 数据库不通时如实报告 degraded，而不是写死 healthy
        checks.put("status", "up".equals(db.get("status")) ? "healthy" : "degraded");
        return BomResponse.ok(checks);
    }

    private Map<String, Object> checkDatabase() {
        Map<String, Object> db = new LinkedHashMap<>();
        long start = System.currentTimeMillis();
        try (Connection conn = dataSource.getConnection()) {
            if (conn.isValid(3)) {
                db.put("status", "up");
                db.put("latency_ms", System.currentTimeMillis() - start);
            } else {
                db.put("status", "down");
                db.put("error", "connection invalid");
            }
        } catch (Exception e) {
            db.put("status", "down");
            db.put("error", e.getMessage());
        }
        return db;
    }
}
