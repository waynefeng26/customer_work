package com.richard.fyoung.bom.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BomJobCreationToolTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private BomJobMapper jobMapper;
    private BomFileMapper fileMapper;
    private BomJobCreationTool tool;

    @BeforeEach
    void setUp() {
        jobMapper = Mockito.mock(BomJobMapper.class);
        fileMapper = Mockito.mock(BomFileMapper.class);
        tool = new BomJobCreationTool(jobMapper, fileMapper, new BomProperties(), mapper);
    }

    @Test
    void withoutRequiredArgsReturnsFormPayloadWithDeptOptionsAndDefaults() throws Exception {
        JsonNode json = mapper.readTree(call(null, null, null, null, null));

        assertThat(json.get("__formRequired").asBoolean()).isTrue();
        assertThat(json.get("formType").asText()).isEqualTo("bom_job_creation");
        assertThat(json.at("/options/depts/0/value").asText()).isEqualTo("2");
        assertThat(json.at("/options/depts/0/label").asText()).startsWith("10-传统家电");
        assertThat(json.at("/options/depts/1/value").asText()).isEqualTo("1");
        assertThat(json.at("/options/materialStatuses/0/label").asText()).isEqualTo("试产");
        assertThat(json.at("/defaults/dept").asText()).isEqualTo("2");
        assertThat(json.at("/defaults/materialStatus/1").asText()).isEqualTo("AP");
        verify(jobMapper, never()).insert(any(BomJobDO.class));
    }

    @Test
    void createsJobWithFormOptionsPersistedInCanonicalJson() throws Exception {
        BomFileDO file = new BomFileDO();
        file.setId(7L);
        file.setOriginalName("a.xlsx");
        when(fileMapper.selectOne(any())).thenReturn(file);

        String result = call("f-1", "500803", "201-A17009A", "1", "CA,AP");

        assertThat(mapper.readTree(result).get("success").asBoolean()).isTrue();
        ArgumentCaptor<BomJobDO> captor = ArgumentCaptor.forClass(BomJobDO.class);
        verify(jobMapper).insert(captor.capture());
        BomJobDO job = captor.getValue();
        assertThat(job.getCustomerCode()).isEqualTo("500803");
        assertThat(job.getOwnerDept()).isEqualTo("1");
        JsonNode options = mapper.readTree(job.getOptions());
        assertThat(options.get("dept").asText()).isEqualTo("1");
        assertThat(options.get("material_status").get(0).asText()).isEqualTo("CA");
        assertThat(options.get("cust_version_no").asText()).isEqualTo("123");
        assertThat(options.get("remark").asText()).isEqualTo("456");
        assertThat(options.get("exclude_loa").asBoolean()).isTrue();
        assertThat(options.get("aml_match_brand").asBoolean()).isFalse();
    }

    @Test
    void illegalOptionReturnsErrorWithoutInsert() throws Exception {
        String result = call("f-1", "500803", null, "9", "CA");

        JsonNode json = mapper.readTree(result);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("error").asText()).contains("所属部门不合法");
        verify(jobMapper, never()).insert(any(BomJobDO.class));
    }

    @Test
    void jobTenantIdComesFromParamWhenNoContext() {
        assertThat(insertedJob("t1").getTenantId()).isEqualTo("t1");
    }

    @Test
    void jobTenantIdPrefersTenantContextOverParam() {
        BomJobDO job = TenantContext.callWith("ctx-tenant", () -> insertedJob("t1"));
        assertThat(job.getTenantId()).isEqualTo("ctx-tenant");
    }

    @Test
    void blankOrMissingTenantParamFallsBackToContextThenDefault() {
        assertThat(TenantContext.callWith("ctx-tenant", () -> insertedJob("")).getTenantId())
            .isEqualTo("ctx-tenant");
        assertThat(insertedJob("  ").getTenantId()).isEqualTo(TenantContext.DEFAULT);
        assertThat(insertedJob(null).getTenantId()).isEqualTo(TenantContext.DEFAULT);
    }

    private BomJobDO insertedJob(String tenantId) {
        Mockito.clearInvocations(jobMapper);
        BomFileDO file = new BomFileDO();
        file.setId(7L);
        when(fileMapper.selectOne(any())).thenReturn(file);
        tool.createBomJob("f-1", "500803", null, "OEM", "2", null, null,
            "CA", "1", "true", "true", "false", "sess", tenantId, "u1");
        ArgumentCaptor<BomJobDO> captor = ArgumentCaptor.forClass(BomJobDO.class);
        verify(jobMapper).insert(captor.capture());
        return captor.getValue();
    }

    private String call(String fileUuid, String customerCode, String projectNo, String dept, String status) {
        return tool.createBomJob(fileUuid, customerCode, projectNo, "OEM", dept, "123", "456",
            status, "1", "false", "1", "0", "sess", "t1", "u1");
    }
}
