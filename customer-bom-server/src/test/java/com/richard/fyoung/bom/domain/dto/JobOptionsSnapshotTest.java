package com.richard.fyoung.bom.domain.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.dto.CreateBomRequest;
import com.richard.fyoung.bom.domain.enums.BomDept;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JobOptionsSnapshotTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void deptKeyMapsToMaterialPrefix() {
        // 约定：1=汽车电子→20 开头，2=传统家电→10 开头（曾被配置反过来）
        assertThat(BomDept.require("1").materialPrefix()).isEqualTo("20");
        assertThat(BomDept.require("2").materialPrefix()).isEqualTo("10");
        assertThat(BomDept.ofOrDefault(null)).isEqualTo(BomDept.TRADITIONAL);
    }

    @Test
    void roundTripThroughSnakeCaseJson() throws Exception {
        JobOptionsSnapshot original = JobOptionsSnapshot.builder()
            .dept("1").materialStatus(List.of("AP")).mergeTags(2)
            .excludeCustomerSupply(false).excludeLoa(true).amlMatchBrand(true)
            .custVersionNo("V3").remark("r").build();

        JobOptionsSnapshot parsed = JobOptionsSnapshot.parse(mapper.writeValueAsString(original.toMap()), mapper);

        assertThat(parsed).isEqualTo(original);
    }

    @Test
    void parseToleratesLegacyAndMalformedData() {
        // 历史 camelCase、逗号字符串、"1"/"0" 布尔
        JobOptionsSnapshot legacy = JobOptionsSnapshot.parse(
            "{\"dept\":\"1\",\"materialStatus\":[\"AP\",\"CA\"],\"excludeLoa\":false}", mapper);
        assertThat(legacy.getDept()).isEqualTo("1");
        assertThat(legacy.getMaterialStatus()).containsExactly("AP", "CA");
        assertThat(legacy.isExcludeLoa()).isFalse();

        JobOptionsSnapshot mcp = JobOptionsSnapshot.parse(
            "{\"dept\":\"2\",\"material_status\":\"CA,AP\",\"exclude_loa\":\"0\"}", mapper);
        assertThat(mcp.getMaterialStatus()).containsExactly("CA", "AP");
        assertThat(mcp.isExcludeLoa()).isFalse();

        for (String bad : new String[]{null, "", "  ", "{not json", "{}"}) {
            JobOptionsSnapshot d = JobOptionsSnapshot.parse(bad, mapper);
            assertThat(d.getDept()).isEqualTo("2");
            assertThat(d.getMaterialStatus()).containsExactly("CA", "AP");
            assertThat(d.getMergeTags()).isEqualTo(1);
            assertThat(d.isExcludeCustomerSupply()).isTrue();
            assertThat(d.isAmlMatchBrand()).isFalse();
        }
    }

    /** 与匹配服务真实入参样例逐字段对照（值与类型都是 String，布尔项为 "1"/"0"）。 */
    @Test
    void serializedRequestMatchesMatchServiceSamplePayload() throws Exception {
        JobOptionsSnapshot s = JobOptionsSnapshot.builder()
            .dept("2").materialStatus(List.of("CA", "AP")).mergeTags(1)
            .excludeCustomerSupply(true).excludeLoa(true).amlMatchBrand(false)
            .custVersionNo("123").remark("456").build();

        CreateBomRequest req = s.applyTo(CreateBomRequest.builder()
            .custId("500803").projectNo("201-A17009A")
            .importFilePath("http://10.16.9.97/hip-bucket/temp/x.xlsx")
            .transformTemplateId("c1e57ffbffb34af99e22b794e92c5182")).build();

        var json = mapper.readTree(mapper.writeValueAsString(req));
        assertThat(json.get("custId").asText()).isEqualTo("500803");
        assertThat(json.get("projectNo").asText()).isEqualTo("201-A17009A");
        assertThat(json.get("custVersionNo").asText()).isEqualTo("123");
        assertThat(json.get("remarks").asText()).isEqualTo("456");
        assertThat(json.get("mergeTags").isTextual()).isTrue();
        assertThat(json.get("mergeTags").asText()).isEqualTo("1");
        assertThat(json.get("dept").asText()).isEqualTo("2");
        assertThat(json.get("isCustomerSupply").asText()).isEqualTo("1");
        assertThat(json.get("loaIdentification").asText()).isEqualTo("1");
        assertThat(json.get("amlMatchBrand").asText()).isEqualTo("0");
        assertThat(json.get("materialStatus").asText()).isEqualTo("CA,AP");
    }

    @Test
    void ofStrictParsesFormValuesPassedThroughLlmAsStrings() {
        JobOptionsSnapshot s = JobOptionsSnapshot.ofStrict("1", "试产, AP", "0", "false", "是", "1", " V2 ", " ");

        assertThat(s.getDept()).isEqualTo("1");
        assertThat(s.getMaterialStatus()).containsExactly("CA", "AP");
        assertThat(s.getMergeTags()).isZero();
        assertThat(s.isExcludeCustomerSupply()).isFalse();
        assertThat(s.isExcludeLoa()).isTrue();
        assertThat(s.isAmlMatchBrand()).isTrue();
        assertThat(s.getCustVersionNo()).isEqualTo("V2");
        assertThat(s.getRemark()).isNull();

        // 全空 → 默认值
        JobOptionsSnapshot d = JobOptionsSnapshot.ofStrict(null, null, null, null, null, null, null, null);
        assertThat(d.getDept()).isEqualTo("2");
        assertThat(d.getMaterialStatus()).containsExactly("CA", "AP");
        assertThat(d.getMergeTags()).isEqualTo(1);
    }

    @Test
    void ofStrictRejectsIllegalValues() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> JobOptionsSnapshot.ofStrict("9", null, null, null, null, null, null, null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> JobOptionsSnapshot.ofStrict(null, "CA,02", null, null, null, null, null, null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> JobOptionsSnapshot.ofStrict(null, null, "3", null, null, null, null, null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> JobOptionsSnapshot.ofStrict(null, null, null, "maybe", null, null, null, null));
    }

    @Test
    void appliesAllFormFieldsToMatchServiceRequest() {
        JobOptionsSnapshot s = JobOptionsSnapshot.builder()
            .dept("1").materialStatus(List.of("CA", "AP")).mergeTags(0)
            .excludeCustomerSupply(true).excludeLoa(false).amlMatchBrand(true)
            .custVersionNo("V9").remark("备注").build();

        CreateBomRequest req = s.applyTo(CreateBomRequest.builder().custId("500590").projectNo("P1")).build();

        assertThat(req.getCustId()).isEqualTo("500590");
        assertThat(req.getDept()).isEqualTo("1");
        assertThat(req.getMaterialStatus()).isEqualTo("CA,AP");
        assertThat(req.getMergeTags()).isEqualTo("0");
        assertThat(req.getIsCustomerSupply()).isEqualTo("1");
        assertThat(req.getLoaIdentification()).isEqualTo("0");
        assertThat(req.getAmlMatchBrand()).isEqualTo("1");
        assertThat(req.getCustVersionNo()).isEqualTo("V9");
        assertThat(req.getRemarks()).isEqualTo("备注");
    }
}
