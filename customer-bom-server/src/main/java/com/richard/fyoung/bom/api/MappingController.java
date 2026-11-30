package com.richard.fyoung.bom.api;

import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.dto.ConfirmMappingRequest;
import com.richard.fyoung.bom.service.MappingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 列映射确认接口。 */
@Slf4j
@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
@RequiredArgsConstructor
public class MappingController {

    private final MappingService mappingService;

    @GetMapping("/sheets")
    public BomResponse<Map<String, Object>> getSheets(@PathVariable String jobUuid) {
        try {
            return BomResponse.ok(mappingService.getMappingInfo(jobUuid));
        } catch (Exception e) {
            log.error("getSheets failed", e);
            return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
        }
    }

    @GetMapping("/mapping")
    public BomResponse<Map<String, Object>> getMapping(@PathVariable String jobUuid) {
        try {
            return BomResponse.ok(mappingService.getMappingInfo(jobUuid));
        } catch (IllegalArgumentException e) {
            return BomResponse.error(40401, e.getMessage());
        } catch (Exception e) {
            log.error("getMapping failed", e);
            return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
        }
    }

    @PutMapping("/mapping")
    public BomResponse<Void> confirmMapping(@PathVariable String jobUuid,
                                            @Valid @RequestBody ConfirmMappingRequest request) {
        try {
            mappingService.confirmMapping(jobUuid, request);
            return BomResponse.ok();
        } catch (IllegalStateException e) {
            return BomResponse.error(BomErrorCode.STATUS_CONFLICT);
        } catch (IllegalArgumentException e) {
            return BomResponse.error(40401, e.getMessage());
        } catch (Exception e) {
            log.error("confirmMapping failed", e);
            return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
        }
    }
}
