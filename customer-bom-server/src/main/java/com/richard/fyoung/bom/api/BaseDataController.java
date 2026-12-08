package com.richard.fyoung.bom.api;

import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.dto.CustomerInfoVO;
import com.richard.fyoung.bom.domain.dto.PageResult;
import com.richard.fyoung.bom.domain.dto.ProjectInfoVO;
import com.richard.fyoung.bom.service.BaseDataQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 基础数据查询（只读）：客户 / 项目，数据来自 jeecg-boot 库。
 * <p>仅要求已登录（由 {@code BomSecurityConfig} 统一拦截），不额外要求 BOM 权限码；
 * 库不可达时由 {@code GlobalExceptionHandler} 转成 503 + {@code BASE_DATA_UNAVAILABLE}。</p>
 */
@RestController
@RequestMapping("/api/bom")
@RequiredArgsConstructor
public class BaseDataController {

    private final BaseDataQueryService queryService;

    /** 客户检索：{@code GET /api/bom/customers?keyword=&ruleType=&page=1&size=20}。 */
    @GetMapping("/customers")
    public BomResponse<PageResult<CustomerInfoVO>> customers(
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String ruleType,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "" + BaseDataQueryService.DEFAULT_PAGE_SIZE) int size) {
        return BomResponse.ok(queryService.pageCustomers(keyword, ruleType, page, size));
    }

    /** 按客户编码查询单个客户。 */
    @GetMapping("/customers/{customerCode}")
    public BomResponse<CustomerInfoVO> customer(@PathVariable String customerCode) {
        return queryService.getCustomer(customerCode)
            .map(BomResponse::ok)
            .orElseGet(() -> BomResponse.error(40401, "客户不存在: " + customerCode));
    }

    /** 项目检索：{@code GET /api/bom/projects?keyword=&customerNo=&projectType=&page=1&size=20}。 */
    @GetMapping("/projects")
    public BomResponse<PageResult<ProjectInfoVO>> projects(
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String customerNo,
        @RequestParam(required = false) String projectType,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "" + BaseDataQueryService.DEFAULT_PAGE_SIZE) int size) {
        return BomResponse.ok(queryService.pageProjects(keyword, customerNo, projectType, page, size));
    }

    /** 按项目编号查询（编号无唯一约束，返回列表）。 */
    @GetMapping("/projects/by-no/{projectNo}")
    public BomResponse<List<ProjectInfoVO>> projectsByNo(@PathVariable String projectNo) {
        return BomResponse.ok(queryService.listProjectsByNo(projectNo));
    }
}
