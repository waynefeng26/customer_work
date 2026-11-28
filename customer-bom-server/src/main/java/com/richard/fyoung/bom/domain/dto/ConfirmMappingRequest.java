package com.richard.fyoung.bom.domain.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class ConfirmMappingRequest {

    @NotNull
    private Integer headerRow;

    @NotNull
    private Integer dataStartRow;

    @NotNull
    private Map<String, String> mappings;

    private List<ManufacturerGroup> manufacturerGroups;

    private boolean saveProfile = false;
    private boolean autoConfirmNextTime = false;

    @Data
    public static class ManufacturerGroup {
        private int group;
        private String mfrColumn;
        private String mpnColumn;
    }
}
