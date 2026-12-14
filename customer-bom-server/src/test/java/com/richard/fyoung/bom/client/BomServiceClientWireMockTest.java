package com.richard.fyoung.bom.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.richard.fyoung.bom.client.dto.*;
import com.richard.fyoung.bom.config.BomProperties;
import org.junit.jupiter.api.*;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.web.client.RestTemplate;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * BomServiceClient WireMock 集成测试。
 * <p>纯 JUnit + WireMock，不启动 Spring 上下文，速度快。
 * 验证 HTTP 请求路径、参数、返回体解析的正确性。</p>
 */
class BomServiceClientWireMockTest {

    private static WireMockServer wireMock;
    private BomServiceClient client;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock != null) wireMock.stop();
    }

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        BomProperties props = new BomProperties();
        RestTemplate restTemplate = new RestTemplateBuilder()
            .rootUri("http://localhost:" + wireMock.port())
            .build();
        client = new BomServiceClient(restTemplate, props, new ObjectMapper());
    }

    // ===================== createCustomerBom =====================

    @Test
    void createCustomerBom_success() {
        wireMock.stubFor(post(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .willReturn(okJson("""
                {"success": true, "message": "添加成功！", "result": "添加成功！"}
                """)));

        CreateBomRequest request = CreateBomRequest.builder()
            .custId("CUST001")
            .projectNo("PROJ001")
            .importFilePath("http://minio:9000/bom-files/standard.xlsx")
            .dept("2")
            .build();

        // jeecg 的 add 不返回记录 ID（result 只是提示语）：返回值必须是我们预分配的 id，且随请求体发出
        String bomId = client.createCustomerBom(request);
        assertTrue(bomId.matches("[0-9a-f]{32}"), "预分配的 id 应为 32 位 UUID: " + bomId);
        assertEquals(bomId, request.getId());

        wireMock.verify(postRequestedFor(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .withRequestBody(containing("CUST001"))
            .withRequestBody(containing("PROJ001"))
            .withRequestBody(matchingJsonPath("$.id", equalTo(bomId))));
    }

    @Test
    void createCustomerBom_keepsCallerAssignedId() {
        wireMock.stubFor(post(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .willReturn(okJson("{\"success\": true, \"result\": \"添加成功！\"}")));

        String bomId = client.createCustomerBom(CreateBomRequest.builder().id("my-id-1").custId("C").build());
        assertEquals("my-id-1", bomId);
        wireMock.verify(postRequestedFor(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .withRequestBody(matchingJsonPath("$.id", equalTo("my-id-1"))));
    }

    // ===================== uploadTempFile =====================

    @Test
    void uploadTempFile_returnsUrlFromMessage_andSendsMultipart() {
        wireMock.stubFor(post(urlPathEqualTo("/sys/common/upload"))
            .withQueryParam("biz", equalTo("temp"))
            .willReturn(okJson("""
                {"success": true, "message": "http://10.16.9.97/hip-bucket/temp/a_1796.xlsx", "code": 200}
                """)));

        String url = client.uploadTempFile("a.xlsx", new byte[] {1, 2, 3});
        assertEquals("http://10.16.9.97/hip-bucket/temp/a_1796.xlsx", url);

        wireMock.verify(postRequestedFor(urlPathEqualTo("/sys/common/upload"))
            .withHeader("Content-Type", containing("multipart/form-data"))
            .withRequestBody(containing("name=\"file\""))
            .withRequestBody(containing("filename=\"a.xlsx\"")));
    }

    @Test
    void uploadTempFile_failureMessage_throws() {
        wireMock.stubFor(post(urlPathEqualTo("/sys/common/upload"))
            .willReturn(okJson("{\"success\": false, \"message\": \"上传失败！\"}")));

        BomServiceException ex = assertThrows(BomServiceException.class,
            () -> client.uploadTempFile("a.xlsx", new byte[] {1}));
        assertTrue(ex.getMessage().contains("上传失败"));
    }

    @Test
    void uploadTempFile_nonHttpMessage_throws() {
        wireMock.stubFor(post(urlPathEqualTo("/sys/common/upload"))
            .willReturn(okJson("{\"success\": true, \"message\": \"temp/a.xlsx\"}")));

        assertThrows(BomServiceException.class, () -> client.uploadTempFile("a.xlsx", new byte[] {1}));
    }

    // ===================== findConvertStatus =====================

    @Test
    void findConvertStatus_notFound_returnsEmpty() {
        wireMock.stubFor(get(urlPathEqualTo("/bmcustomerbom/bmCustomerBom/queryById"))
            .willReturn(okJson("{\"success\": false, \"message\": \"未找到对应数据\", \"result\": null}")));

        assertTrue(client.findConvertStatus("nope").isEmpty());
    }

    @Test
    void findConvertStatus_found_returnsStatus() {
        wireMock.stubFor(get(urlPathEqualTo("/bmcustomerbom/bmCustomerBom/queryById"))
            .willReturn(okJson("{\"success\": true, \"result\": {\"id\": \"b1\", \"transformHrtBom\": 1}}")));

        BomStatusResponse resp = client.findConvertStatus("b1").orElseThrow();
        assertEquals(1, resp.getTransformHrtBom());
    }

    @Test
    void createCustomerBom_carriesAccessTokenAndFullBody() {
        wireMock.stubFor(post(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .willReturn(okJson("{\"success\": true, \"result\": \"bom-1\"}")));

        BomProperties props = new BomProperties();
        props.setServiceUrl("http://localhost:" + wireMock.port());
        props.setServiceAccessToken("test-token");
        BomServiceClient configured = new BomServiceClient(
            new com.richard.fyoung.bom.config.BomServiceClientConfig()
                .bomServiceRestTemplate(new RestTemplateBuilder(), props),
            props, new ObjectMapper());

        configured.createCustomerBom(CreateBomRequest.builder().custId("600001").build());

        wireMock.verify(postRequestedFor(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .withHeader("X-Access-Token", equalTo("test-token"))
            .withHeader("Content-Type", containing("application/json"))
            .withRequestBody(matchingJsonPath("$.id", matching("[0-9a-f]{32}")))
            .withRequestBody(matchingJsonPath("$.importNo", equalTo("")))
            .withRequestBody(matchingJsonPath("$.coordinatePath", equalTo("")))
            .withRequestBody(matchingJsonPath("$.transformTemplateId",
                equalTo(props.getTransformTemplateId()))));
    }

    @Test
    void createCustomerBom_businessError() {
        wireMock.stubFor(post(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .willReturn(okJson("""
                {"success": false, "message": "客户编码不存在", "result": null}
                """)));

        CreateBomRequest request = CreateBomRequest.builder()
            .custId("INVALID")
            .build();

        BomServiceException ex = assertThrows(BomServiceException.class,
            () -> client.createCustomerBom(request));
        assertTrue(ex.getMessage().contains("客户编码不存在"));
    }

    @Test
    void createCustomerBom_serverError() {
        wireMock.stubFor(post(urlEqualTo("/bmcustomerbom/bmCustomerBom/add"))
            .willReturn(serverError().withBody("Internal Server Error")));

        CreateBomRequest request = CreateBomRequest.builder().custId("CUST001").build();

        BomServiceException ex = assertThrows(BomServiceException.class,
            () -> client.createCustomerBom(request));
        assertEquals(500, ex.getHttpStatus());
    }

    // ===================== getConvertStatus =====================

    @Test
    void getConvertStatus_completed() {
        wireMock.stubFor(get(urlPathEqualTo("/bmcustomerbom/bmCustomerBom/queryById"))
            .withQueryParam("id", equalTo("bom-123"))
            .willReturn(okJson("""
                {
                    "success": true,
                    "result": {
                        "id": "bom-123",
                        "custId": "CUST001",
                        "importNo": "CUST001_20261130",
                        "transformHrtBom": 0,
                        "transformTemplateId": "tpl-001",
                        "importFilePath": "http://minio/standard.xlsx"
                    }
                }
                """)));

        BomStatusResponse resp = client.getConvertStatus("bom-123");
        assertEquals("bom-123", resp.getId());
        assertEquals(0, resp.getTransformHrtBom());
        assertEquals("CUST001_20261130", resp.getImportNo());
        assertEquals("CUST001", resp.getCustId());
    }

    @Test
    void getConvertStatus_inProgress() {
        wireMock.stubFor(get(urlPathEqualTo("/bmcustomerbom/bmCustomerBom/queryById"))
            .willReturn(okJson("""
                {
                    "success": true,
                    "result": {
                        "id": "bom-123",
                        "transformHrtBom": 1,
                        "importNo": null
                    }
                }
                """)));

        BomStatusResponse resp = client.getConvertStatus("bom-123");
        assertEquals(1, resp.getTransformHrtBom());
    }

    @Test
    void getConvertStatus_failed() {
        wireMock.stubFor(get(urlPathEqualTo("/bmcustomerbom/bmCustomerBom/queryById"))
            .willReturn(okJson("""
                {"success": true, "result": {"id": "bom-123", "transformHrtBom": 2}}
                """)));

        BomStatusResponse resp = client.getConvertStatus("bom-123");
        assertEquals(2, resp.getTransformHrtBom());
    }

    @Test
    void getConvertStatus_notFound() {
        wireMock.stubFor(get(urlPathEqualTo("/bmcustomerbom/bmCustomerBom/queryById"))
            .willReturn(notFound()));

        assertThrows(BomServiceException.class,
            () -> client.getConvertStatus("nonexistent"));
    }

    // ===================== getEarlyBomList =====================

    @Test
    void getEarlyBomList_withResults() {
        wireMock.stubFor(get(urlPathEqualTo("/bom/bmHetEarlyBom/list"))
            .withQueryParam("custNo", equalTo("CUST001"))
            .withQueryParam("importNo", equalTo("CUST001_20261130"))
            .withQueryParam("pageNo", equalTo("1"))
            .withQueryParam("pageSize", equalTo("100"))
            .willReturn(okJson("""
                {
                    "success": true,
                    "code": 200,
                    "result": {
                        "records": [
                            {
                                "id": "row-1",
                                "generateNum": 1,
                                "custMaterialNo": "ABC-100",
                                "description": "10uF 25V X7R 0805",
                                "hetMaterialNo": "20001234",
                                "materialName": "MLCC 10uF 25V X7R 0805",
                                "major": "MAIN",
                                "status": 1,
                                "custNo": "CUST001",
                                "importNo": "CUST001_20261130"
                            },
                            {
                                "id": "row-2",
                                "generateNum": 2,
                                "custMaterialNo": "ABC-200",
                                "description": "100nF 16V X7R 0402",
                                "hetMaterialNo": null,
                                "major": "MAIN",
                                "status": 0,
                                "custNo": "CUST001",
                                "importNo": "CUST001_20261130"
                            }
                        ],
                        "total": 2,
                        "size": 100,
                        "current": 1,
                        "pages": 1
                    }
                }
                """)));

        EarlyBomQuery query = EarlyBomQuery.builder()
            .custNo("CUST001")
            .importNo("CUST001_20261130")
            .pageNo(1).pageSize(100)
            .build();

        EarlyBomPageResponse resp = client.getEarlyBomList(query);
        assertTrue(resp.isSuccess());
        assertEquals(2, resp.getResult().getTotal());
        assertEquals(2, resp.getResult().getRecords().size());

        // 验证已匹配行
        EarlyBomPageResponse.EarlyBomRow matched = resp.getResult().getRecords().get(0);
        assertEquals("row-1", matched.getId());
        assertEquals("20001234", matched.getHetMaterialNo());
        assertEquals(1, matched.getStatus());

        // 验证未匹配行
        EarlyBomPageResponse.EarlyBomRow unmatched = resp.getResult().getRecords().get(1);
        assertEquals("row-2", unmatched.getId());
        assertNull(unmatched.getHetMaterialNo());
        assertEquals(0, unmatched.getStatus());
    }

    @Test
    void getEarlyBomList_withStatusFilter() {
        wireMock.stubFor(get(urlPathEqualTo("/bom/bmHetEarlyBom/list"))
            .withQueryParam("status", equalTo("1"))
            .willReturn(okJson("""
                {
                    "success": true,
                    "result": {
                        "records": [{"id": "row-1", "status": 1, "hetMaterialNo": "20001234"}],
                        "total": 1, "size": 100, "current": 1, "pages": 1
                    }
                }
                """)));

        EarlyBomQuery query = EarlyBomQuery.builder()
            .custNo("CUST001")
            .importNo("IMP001")
            .status(1)
            .pageNo(1).pageSize(100)
            .build();

        EarlyBomPageResponse resp = client.getEarlyBomList(query);
        assertEquals(1, resp.getResult().getTotal());
        assertEquals(1, resp.getResult().getRecords().get(0).getStatus());

        wireMock.verify(getRequestedFor(urlPathEqualTo("/bom/bmHetEarlyBom/list"))
            .withQueryParam("status", equalTo("1")));
    }

    @Test
    void getEarlyBomList_serverError() {
        wireMock.stubFor(get(urlPathEqualTo("/bom/bmHetEarlyBom/list"))
            .willReturn(serverError()));

        EarlyBomQuery query = EarlyBomQuery.builder()
            .custNo("CUST001").importNo("IMP001")
            .pageNo(1).pageSize(100)
            .build();

        assertThrows(BomServiceException.class,
            () -> client.getEarlyBomList(query));
    }

    // ===================== P3/P4/P6 阶段方法 =====================

    @Test
    void supplementResult_success() {
        wireMock.stubFor(post(urlPathEqualTo("/bom/bmHetEarlyBom/supplement"))
            .willReturn(okJson("{\"code\":0,\"message\":\"ok\"}")));

        var result = client.supplementResult("bom-123", new SupplementRequest());
        assertNotNull(result);
        assertEquals("ok", result.get("message"));
    }

    @Test
    void supplementResult_serverError_throwsBomServiceException() {
        wireMock.stubFor(post(urlPathEqualTo("/bom/bmHetEarlyBom/supplement"))
            .willReturn(serverError()));

        assertThrows(BomServiceException.class,
            () -> client.supplementResult("bom-123", new SupplementRequest()));
    }

    @Test
    void writeEarlyBom_throwsNotImplemented() {
        assertThrows(UnsupportedOperationException.class,
            () -> client.writeEarlyBom("bom-123", "review-1"));
    }

    @Test
    void writeMapping_throwsNotImplemented() {
        assertThrows(UnsupportedOperationException.class,
            () -> client.writeMapping(java.util.Map.of()));
    }
}
