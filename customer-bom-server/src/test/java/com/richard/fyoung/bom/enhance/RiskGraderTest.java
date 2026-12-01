package com.richard.fyoung.bom.enhance;

import com.richard.fyoung.bom.domain.enums.ReasonCode;
import com.richard.fyoung.bom.domain.enums.RiskLevel;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RiskGraderTest {

    private RiskGrader riskGrader;

    @BeforeEach
    void setUp() {
        riskGrader = new RiskGrader(
                mock(BomMatchResultMapper.class),
                mock(BomJobMapper.class),
                new ObjectMapper());
    }

    @Test
    void computeRisk_green_crossPass() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_MAPPING), "PASS");
        assertEquals(RiskLevel.GREEN, risk);
    }

    @Test
    void computeRisk_green_noCross() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_HIST), null);
        assertEquals(RiskLevel.GREEN, risk);
    }

    @Test
    void computeRisk_yellow_histDesc() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_HIST_DESC), null);
        assertEquals(RiskLevel.YELLOW, risk);
    }

    @Test
    void computeRisk_orange_paramPartial() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_PARAM_PARTIAL), null);
        assertEquals(RiskLevel.ORANGE, risk);
    }

    @Test
    void computeRisk_orange_crossWarn() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_MAPPING), "WARN");
        assertEquals(RiskLevel.ORANGE, risk);
    }

    @Test
    void computeRisk_red_crossFail() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_MAPPING), "FAIL");
        assertEquals(RiskLevel.RED, risk);
    }

    @Test
    void computeRisk_red_crossWarn_plus_orange() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_PARAM_PARTIAL), "WARN");
        assertEquals(RiskLevel.RED, risk);
    }

    @Test
    void computeRisk_gray_noMatch() {
        RiskLevel risk = riskGrader.computeRisk(List.of(ReasonCode.R_NO_MATCH), null);
        assertEquals(RiskLevel.GRAY, risk);
    }

    @Test
    void computeRisk_worst_wins() {
        RiskLevel risk = riskGrader.computeRisk(
                List.of(ReasonCode.R_MAPPING, ReasonCode.R_PARAM_PARTIAL), null);
        assertEquals(RiskLevel.ORANGE, risk, "ORANGE > GREEN，取最严重");
    }

    @Test
    void computeRisk_emptyReasons_green() {
        RiskLevel risk = riskGrader.computeRisk(List.of(), null);
        assertEquals(RiskLevel.GREEN, risk);
    }
}
