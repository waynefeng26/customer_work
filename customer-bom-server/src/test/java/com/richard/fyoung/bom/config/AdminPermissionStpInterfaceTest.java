package com.richard.fyoung.bom.config;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 BOM 通过 admin 接口取权限码：成功、缓存、fail-closed、无 token。 */
class AdminPermissionStpInterfaceTest {

    private static final String PATH = "/api/auth/permissions";

    private static WireMockServer wireMock;
    private final AtomicReference<String> token = new AtomicReference<>("tok-1");
    private BomProperties.Auth auth;

    @BeforeAll
    static void start() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stop() {
        if (wireMock != null) wireMock.stop();
    }

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        token.set("tok-1");
        auth = new BomProperties.Auth();
        auth.setAdminUrl("http://localhost:" + wireMock.port() + "/");
        auth.setPermissionCacheTtlSeconds(60);
    }

    private AdminPermissionStpInterface newSubject() {
        return new AdminPermissionStpInterface(new RestTemplateBuilder().build(), auth,
            token::get, () -> "Authorization");
    }

    @Test
    void fetchesPermissionsFromAdmin_withRawTokenHeader() {
        wireMock.stubFor(get(urlEqualTo(PATH)).willReturn(okJson("""
            {"code":0,"message":"success","data":["bom:create","bom:review"]}
            """)));

        List<String> perms = newSubject().getPermissionList(1L, "login");

        assertEquals(List.of("bom:create", "bom:review"), perms);
        wireMock.verify(getRequestedFor(urlEqualTo(PATH)).withHeader("Authorization", equalTo("tok-1")));
    }

    @Test
    void secondCallHitsCache() {
        wireMock.stubFor(get(urlEqualTo(PATH)).willReturn(okJson("""
            {"code":0,"data":["bom:create"]}
            """)));
        AdminPermissionStpInterface subject = newSubject();

        subject.getPermissionList(1L, "login");
        subject.getPermissionList(1L, "login");

        wireMock.verify(1, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void differentTokensAreCachedSeparately() {
        wireMock.stubFor(get(urlEqualTo(PATH)).willReturn(okJson("""
            {"code":0,"data":["bom:create"]}
            """)));
        AdminPermissionStpInterface subject = newSubject();

        subject.getPermissionList(1L, "login");
        token.set("tok-2");
        subject.getPermissionList(2L, "login");

        wireMock.verify(2, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void adminServerError_failsClosed_andIsNotCached() {
        wireMock.stubFor(get(urlEqualTo(PATH)).willReturn(serverError()));
        AdminPermissionStpInterface subject = newSubject();

        assertTrue(subject.getPermissionList(1L, "login").isEmpty());
        assertTrue(subject.getPermissionList(1L, "login").isEmpty());

        // 失败不缓存：两次调用都要打到 admin 重试
        wireMock.verify(2, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void adminBusinessError_failsClosed() {
        wireMock.stubFor(get(urlEqualTo(PATH)).willReturn(okJson("""
            {"code":401,"message":"未登录","data":null}
            """)));

        assertTrue(newSubject().getPermissionList(1L, "login").isEmpty());
    }

    @Test
    void adminUnreachable_failsClosed() {
        auth.setAdminUrl("http://localhost:1");
        auth.setTimeoutMs(500);

        assertTrue(newSubject().getPermissionList(1L, "login").isEmpty());
    }

    @Test
    void recoversAfterAdminComesBack() {
        wireMock.stubFor(get(urlEqualTo(PATH)).willReturn(serverError()));
        AdminPermissionStpInterface subject = newSubject();
        assertTrue(subject.getPermissionList(1L, "login").isEmpty());

        wireMock.stubFor(get(urlEqualTo(PATH)).willReturn(okJson("""
            {"code":0,"data":["bom:create"]}
            """)));

        assertEquals(List.of("bom:create"), subject.getPermissionList(1L, "login"));
    }

    @Test
    void noToken_returnsEmpty_withoutCallingAdmin() {
        token.set(null);

        assertTrue(newSubject().getPermissionList(1L, "login").isEmpty());
        wireMock.verify(0, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void roleListIsEmpty() {
        assertTrue(newSubject().getRoleList(1L, "login").isEmpty());
    }
}
