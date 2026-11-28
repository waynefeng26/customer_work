package com.richard.fyoung.bom.api;

import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.dto.ConfirmMappingRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 列映射确认接口（P1 阶段实现）。 */
@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
public class MappingController {

    @GetMapping("/sheets")
    public BomResponse<Map<String, Object>> getSheets(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/mapping")
    public BomResponse<Map<String, Object>> getMapping(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @PutMapping("/mapping")
    public BomResponse<Void> confirmMapping(@PathVariable String jobUuid,
                                            @Valid @RequestBody ConfirmMappingRequest request) {
        return BomResponse.error(50001, "Not implemented yet");
    }
}
