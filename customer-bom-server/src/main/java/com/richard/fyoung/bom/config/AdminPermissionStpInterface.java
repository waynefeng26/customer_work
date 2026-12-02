package com.richard.fyoung.bom.config;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.stp.StpInterface;
import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Sa-Token 权限数据源：向 admin-server 查询当前登录用户的权限码。
 *
 * <p><b>为什么需要它</b>：BOM 与 admin 共享登录态（同 Redis、同 token-name），所以"是否登录"BOM 自己能判断；
 * 但 {@code @SaCheckPermission} 还需要 {@link StpInterface} 提供权限码，而角色/权限表在 admin 库里，
 * BOM 的 {@code customer_bom} 库没有。没有实现类时 Sa-Token 返回空列表，所有人（含超管）都会 403。</p>
 *
 * <p><b>为什么走 admin 接口而不是复制角色逻辑</b>：admin 的权限解析有超管特判、控制面角色校验、
 * 多租户角色归属等细节，在 BOM 再写一份会悄悄漂移。{@code GET /api/auth/permissions} 就是这套逻辑的出口，
 * 直接复用（用户的同一个 token 去调，admin 以该用户身份解析）。</p>
 *
 * <p><b>失败策略：fail-closed</b>。admin 不可达/返回异常时返回空列表（即拒绝），且不缓存失败结果，
 * 下次请求会重试。宁可暂时 403，也不能在拿不到权限数据时放行。</p>
 */
@Slf4j
@Component
public class AdminPermissionStpInterface implements StpInterface {

    private static final String PERMISSIONS_PATH = "/api/auth/permissions";
    private static final int CACHE_PRUNE_THRESHOLD = 1000;

    private final RestTemplate restTemplate;
    private final String adminUrl;
    private final long cacheTtlMillis;
    private final Supplier<String> tokenSupplier;
    private final Supplier<String> tokenNameSupplier;
    /** key = token 值（不同设备/会话各自独立）。 */
    private final Map<String, CachedPermissions> cache = new ConcurrentHashMap<>();

    @Autowired
    public AdminPermissionStpInterface(RestTemplateBuilder builder, BomProperties properties) {
        this(builder
                .setConnectTimeout(Duration.ofMillis(properties.getAuth().getTimeoutMs()))
                .setReadTimeout(Duration.ofMillis(properties.getAuth().getTimeoutMs()))
                .build(),
            properties.getAuth(),
            StpUtil::getTokenValue,
            () -> SaManager.getConfig().getTokenName());
    }

    /** 测试用：token 与 header 名可注入，避免依赖 Web 请求上下文。 */
    AdminPermissionStpInterface(RestTemplate restTemplate,
                                BomProperties.Auth auth,
                                Supplier<String> tokenSupplier,
                                Supplier<String> tokenNameSupplier) {
        this.restTemplate = restTemplate;
        this.adminUrl = stripTrailingSlash(auth.getAdminUrl());
        this.cacheTtlMillis = Duration.ofSeconds(auth.getPermissionCacheTtlSeconds()).toMillis();
        this.tokenSupplier = tokenSupplier;
        this.tokenNameSupplier = tokenNameSupplier;
    }

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        String token = tokenSupplier.get();
        if (token == null || token.isBlank()) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        CachedPermissions cached = cache.get(token);
        if (cached != null && cached.expireAtMillis() > now) {
            return cached.permissions();
        }
        List<String> fetched = fetchFromAdmin(token);
        if (fetched == null) {
            // 拉取失败：不缓存，且不沿用过期缓存（fail-closed）
            cache.remove(token);
            return List.of();
        }
        if (cacheTtlMillis > 0) {
            if (cache.size() >= CACHE_PRUNE_THRESHOLD) {
                cache.values().removeIf(c -> c.expireAtMillis() <= now);
            }
            cache.put(token, new CachedPermissions(fetched, now + cacheTtlMillis));
        }
        return fetched;
    }

    /** BOM 目前不按角色鉴权，只用权限码。 */
    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        return List.of();
    }

    /** @return 权限码列表；调用失败返回 {@code null}（与"确实没有权限"的空列表区分）。 */
    private List<String> fetchFromAdmin(String token) {
        // admin 前端直接发裸 token（Authorization: <token>），不带 Bearer。
        HttpHeaders headers = new HttpHeaders();
        headers.set(tokenNameSupplier.get(), token);
        try {
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                adminUrl + PERMISSIONS_PATH, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            JsonNode body = response.getBody();
            if (body == null || body.path("code").asInt(-1) != 0 || !body.path("data").isArray()) {
                log.warn("admin 权限接口返回非成功响应: code={}, message={}",
                    body == null ? null : body.path("code").asText(),
                    body == null ? null : body.path("message").asText());
                return null;
            }
            List<String> permissions = new ArrayList<>(body.path("data").size());
            body.path("data").forEach(node -> permissions.add(node.asText()));
            return List.copyOf(permissions);
        } catch (Exception e) {
            log.warn("调用 admin 权限接口失败（按无权限处理）: url={}{}, error={}",
                adminUrl, PERMISSIONS_PATH, e.toString());
            return null;
        }
    }

    private static String stripTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private record CachedPermissions(List<String> permissions, long expireAtMillis) {
    }
}
