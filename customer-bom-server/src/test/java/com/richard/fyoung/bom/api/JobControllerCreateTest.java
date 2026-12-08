package com.richard.fyoung.bom.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.domain.dto.JobOptionsSnapshot;
import com.richard.fyoung.bom.service.BomJobService;
import com.richard.fyoung.bom.service.JobQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 创建任务接口：表单字段校验、规范化与下拉选项。 */
class JobControllerCreateTest {

    private BomJobService jobService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        jobService = Mockito.mock(BomJobService.class);
        mvc = MockMvcBuilders
            .standaloneSetup(new JobController(jobService, Mockito.mock(JobQueryService.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            // classpath 上有 jackson-xml，不显式指定会按 XML 序列化
            .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter())
            .build();
    }

    private static final String FULL_BODY = """
        {
          "fileUuid": "f-1",
          "customerCode": " 500590 ",
          "projectNo": "201-A111101A",
          "custVersionNo": "V1",
          "remark": "测试备注",
          "options": {
            "materialStatus": ["试产", "AP", "ca"],
            "mergeTags": 1,
            "dept": "2",
            "excludeCustomerSupply": false,
            "excludeLoa": false,
            "amlMatchBrand": false
          }
        }
        """;

    @Test
    void createJob_fullFormIsNormalizedAndPassedToService() throws Exception {
        when(jobService.createJob(eq("f-1"), any())).thenReturn("job-1");

        mvc.perform(post("/api/bom/jobs").contentType(MediaType.APPLICATION_JSON).content(FULL_BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(0))
            .andExpect(jsonPath("$.data.jobUuid").value("job-1"));

        ArgumentCaptor<CreateJobRequest> captor = ArgumentCaptor.forClass(CreateJobRequest.class);
        verify(jobService).createJob(eq("f-1"), captor.capture());
        JobOptionsSnapshot snap = captor.getValue().toSnapshot();
        // 中文名/大小写统一成编码，去重并保持选择顺序
        assertThat(snap.getMaterialStatus()).containsExactly("CA", "AP");
        assertThat(snap.getDept()).isEqualTo("2");
        assertThat(snap.getCustVersionNo()).isEqualTo("V1");
        assertThat(snap.getRemark()).isEqualTo("测试备注");
        assertThat(snap.isExcludeCustomerSupply()).isFalse();
        assertThat(snap.isExcludeLoa()).isFalse();
    }

    @Test
    void createJob_missingRequiredFieldsReturnsFieldMessages() throws Exception {
        String body = """
            {"options": {"materialStatus": [], "dept": null, "mergeTags": null,
                          "excludeCustomerSupply": null, "excludeLoa": null, "amlMatchBrand": null}}
            """;

        mvc.perform(post("/api/bom/jobs").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(40001))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.allOf(
                org.hamcrest.Matchers.containsString("请上传客户 BOM 清单"),
                org.hamcrest.Matchers.containsString("请选择客户编号"),
                org.hamcrest.Matchers.containsString("请选择物料状态"),
                org.hamcrest.Matchers.containsString("请选择所属部门"),
                org.hamcrest.Matchers.containsString("请选择是否合并位号"),
                org.hamcrest.Matchers.containsString("请选择是否过滤客供料"),
                org.hamcrest.Matchers.containsString("请选择是否过滤客户专用料标识"),
                org.hamcrest.Matchers.containsString("请选择 AVL 匹配是否需要匹配品牌"))));
        verify(jobService, never()).createJob(any(), any());
    }

    @Test
    void createJob_rejectsUnknownDeptAndMergeTags() throws Exception {
        String body = FULL_BODY.replace("\"dept\": \"2\"", "\"dept\": \"3\"")
            .replace("\"mergeTags\": 1", "\"mergeTags\": 5");

        mvc.perform(post("/api/bom/jobs").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.allOf(
                org.hamcrest.Matchers.containsString("所属部门不合法"),
                org.hamcrest.Matchers.containsString("合并位号取值不合法"))));
    }

    @Test
    void createJob_unknownMaterialStatusIsRejectedWithMessage() throws Exception {
        // 物料状态取值由 toSnapshot 规范化时校验（服务层调用），这里直接验证抛出用户可读消息
        CreateJobRequest req = new ObjectMapper().readValue(
            FULL_BODY.replace("\"试产\", \"AP\", \"ca\"", "\"99\""), CreateJobRequest.class);
        IllegalArgumentException ex = org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class, req::toSnapshot);
        assertThat(ex.getMessage()).isEqualTo("物料状态不合法: 99");
    }

    @Test
    void createJob_serviceIllegalArgumentMessageIsReturned() throws Exception {
        when(jobService.createJob(any(), any())).thenThrow(new IllegalArgumentException("文件不存在: f-1"));

        mvc.perform(post("/api/bom/jobs").contentType(MediaType.APPLICATION_JSON).content(FULL_BODY))
            .andExpect(jsonPath("$.code").value(40001))
            .andExpect(jsonPath("$.message").value("文件不存在: f-1"));
    }

    @Test
    void formOptions_exposeDeptDropdownWithKeys() throws Exception {
        mvc.perform(get("/api/bom/jobs/form-options"))
            .andExpect(status().isOk())
            // 图 2：10-传统家电 key=2 在前；20-汽车电子 key=1 在后
            .andExpect(jsonPath("$.data.depts[0].value").value("2"))
            .andExpect(jsonPath("$.data.depts[0].label").value("10-传统家电【电动工具、国内家电、海外家电等】"))
            .andExpect(jsonPath("$.data.depts[1].value").value("1"))
            .andExpect(jsonPath("$.data.depts[1].label").value("20-汽车电子"))
            .andExpect(jsonPath("$.data.materialStatuses[0].label").value("试产"))
            .andExpect(jsonPath("$.data.materialStatuses[1].label").value("批量"))
            .andExpect(jsonPath("$.data.defaults.dept").value("2"))
            .andExpect(jsonPath("$.data.defaults.materialStatus[0]").value("CA"))
            .andExpect(jsonPath("$.data.defaults.materialStatus[1]").value("AP"));
    }
}
