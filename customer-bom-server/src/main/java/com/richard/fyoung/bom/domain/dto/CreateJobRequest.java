package com.richard.fyoung.bom.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
public class CreateJobRequest {

    @NotBlank
    private String fileUuid;

    @NotBlank
    private String customerCode;

    private String projectNo;

    private String bomType = "OEM";

    @NotNull
    private JobOptions options;

    @Data
    public static class JobOptions {
        private String dept = "2";
        private List<String> materialStatus = List.of("AP", "CA");
        private boolean excludeCustomerSupply = true;
        private boolean excludeLoa = true;
        private boolean amlMatchBrand = false;
        private int mergeTags = 1;
        private boolean enableParamMatch = true;
        private boolean enableCrossCheck = true;
    }
}
