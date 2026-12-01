package com.richard.fyoung.bom.domain.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReasonCodeTest {

    @Test
    void allCodesHaveDescription() {
        for (ReasonCode rc : ReasonCode.values()) {
            assertNotNull(rc.getDescription(), rc.name() + " 应有非空 description");
            assertFalse(rc.getDescription().isBlank(), rc.name() + " description 不应为空白");
        }
    }

    @Test
    void allCodesHaveDefaultRisk() {
        for (ReasonCode rc : ReasonCode.values()) {
            assertNotNull(rc.getDefaultRisk(), rc.name() + " 应有非空 defaultRisk");
        }
    }

    @Test
    void codeReturnsEnumName() {
        for (ReasonCode rc : ReasonCode.values()) {
            assertEquals(rc.name(), rc.code());
        }
    }

    @Test
    void fromCode_valid() {
        assertEquals(ReasonCode.R_MAPPING, ReasonCode.fromCode("R_MAPPING"));
    }

    @Test
    void fromCode_unknown() {
        assertNull(ReasonCode.fromCode("NONEXISTENT"));
    }

    @Test
    void fromCode_null() {
        assertNull(ReasonCode.fromCode(null));
    }
}
