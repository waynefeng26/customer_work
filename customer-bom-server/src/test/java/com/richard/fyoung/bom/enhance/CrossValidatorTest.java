package com.richard.fyoung.bom.enhance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.*;
import com.richard.fyoung.bom.enhance.param.NormAttr;
import com.richard.fyoung.bom.enhance.param.ParamScorer;
import com.richard.fyoung.bom.enhance.param.ParameterExtractor;
import com.richard.fyoung.bom.mapper.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CrossValidatorTest {

    private CrossValidator crossValidator;
    private BomMatchResultMapper resultMapper;
    private MaterialMasterMirrorMapper masterMapper;
    private BomL4MatchProfileMapper profileMapper;
    private MaterialParamNormMapper paramNormMapper;
    private BomParamExtractionMapper extractionMapper;
    private ParameterExtractor parameterExtractor;

    @BeforeEach
    void setUp() {
        resultMapper = mock(BomMatchResultMapper.class);
        masterMapper = mock(MaterialMasterMirrorMapper.class);
        profileMapper = mock(BomL4MatchProfileMapper.class);
        paramNormMapper = mock(MaterialParamNormMapper.class);
        extractionMapper = mock(BomParamExtractionMapper.class);
        parameterExtractor = mock(ParameterExtractor.class);
        ParamScorer paramScorer = new ParamScorer(new ObjectMapper());

        crossValidator = new CrossValidator(
                resultMapper, masterMapper, profileMapper, paramNormMapper,
                extractionMapper, parameterExtractor, paramScorer, new ObjectMapper());
    }

    private BomMatchResultDO makeGreenRow(String extRowId, String materialCode, String description) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setId(1L);
        r.setJobId(100L);
        r.setTenantId("T1");
        r.setExtRowId(extRowId);
        r.setMaterialCode(materialCode);
        r.setMatchStatus(1);
        r.setRiskLevel("GREEN");
        r.setDescription(description);
        r.setWrapper("0603");
        return r;
    }

    private MaterialMasterMirrorDO makeMaster(String materialCode, String l4Code) {
        MaterialMasterMirrorDO m = new MaterialMasterMirrorDO();
        m.setMaterialCode(materialCode);
        m.setLevel4Code(l4Code);
        return m;
    }

    private BomL4MatchProfileDO makeProfile(String l4Code) {
        BomL4MatchProfileDO p = new BomL4MatchProfileDO();
        p.setLevel4Code(l4Code);
        p.setEnabled(true);
        p.setHardAttrs("[\"capacity\",\"voltage\"]");
        p.setSoftAttrs("[\"tolerance\"]");
        p.setSoftWeights("{\"tolerance\":1.0}");
        return p;
    }

    @Test
    void greenRow_allMatch_pass() {
        BomMatchResultDO row = makeGreenRow("R1", "MAT001", "100nF 50V 0603");
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(row));
        when(masterMapper.selectById("MAT001")).thenReturn(makeMaster("MAT001", "11060201"));
        when(profileMapper.selectById("11060201")).thenReturn(makeProfile("11060201"));

        Map<String, NormAttr> customerAttrs = new LinkedHashMap<>();
        customerAttrs.put("capacity", NormAttr.ofNumeric("capacity", "100nF", new BigDecimal("1e-7"), "F", "REGEX"));
        customerAttrs.put("voltage", NormAttr.ofNumeric("voltage", "50V", new BigDecimal("50"), "V", "REGEX"));
        when(parameterExtractor.extractDeterministic("100nF 50V 0603", "0603")).thenReturn(customerAttrs);

        MaterialParamNormDO mp1 = new MaterialParamNormDO();
        mp1.setAttributeCode("capacity");
        mp1.setNormNumber(new BigDecimal("1e-7"));

        MaterialParamNormDO mp2 = new MaterialParamNormDO();
        mp2.setAttributeCode("voltage");
        mp2.setNormNumber(new BigDecimal("50"));

        when(paramNormMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(mp1, mp2));
        when(extractionMapper.insert(ArgumentMatchers.any(BomParamExtractionDO.class))).thenReturn(1);
        when(resultMapper.updateById(ArgumentMatchers.any(BomMatchResultDO.class))).thenReturn(1);

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(1, summary.getPassRows());
        assertEquals(0, summary.getWarnRows());
        assertEquals(0, summary.getFailRows());
    }

    @Test
    void greenRow_hardMismatch_fail() {
        BomMatchResultDO row = makeGreenRow("R2", "MAT002", "100nF 25V 0603");
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(row));
        when(masterMapper.selectById("MAT002")).thenReturn(makeMaster("MAT002", "11060201"));
        when(profileMapper.selectById("11060201")).thenReturn(makeProfile("11060201"));

        Map<String, NormAttr> customerAttrs = new LinkedHashMap<>();
        customerAttrs.put("capacity", NormAttr.ofNumeric("capacity", "100nF", new BigDecimal("1e-7"), "F", "REGEX"));
        customerAttrs.put("voltage", NormAttr.ofNumeric("voltage", "25V", new BigDecimal("25"), "V", "REGEX"));
        when(parameterExtractor.extractDeterministic("100nF 25V 0603", "0603")).thenReturn(customerAttrs);

        MaterialParamNormDO mp1 = new MaterialParamNormDO();
        mp1.setAttributeCode("capacity");
        mp1.setNormNumber(new BigDecimal("1e-7")); // match

        MaterialParamNormDO mp2 = new MaterialParamNormDO();
        mp2.setAttributeCode("voltage");
        mp2.setNormNumber(new BigDecimal("50")); // mismatch: customer 25V vs material 50V

        when(paramNormMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(mp1, mp2));
        when(extractionMapper.insert(ArgumentMatchers.any(BomParamExtractionDO.class))).thenReturn(1);
        when(resultMapper.updateById(ArgumentMatchers.any(BomMatchResultDO.class))).thenReturn(1);

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(0, summary.getPassRows());
        assertEquals(1, summary.getFailRows());
    }

    @Test
    void greenRow_softMismatch_warn() {
        BomMatchResultDO row = makeGreenRow("R3", "MAT003", "100nF 50V ±5% 0603");
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(row));
        when(masterMapper.selectById("MAT003")).thenReturn(makeMaster("MAT003", "11060201"));
        when(profileMapper.selectById("11060201")).thenReturn(makeProfile("11060201"));

        Map<String, NormAttr> customerAttrs = new LinkedHashMap<>();
        customerAttrs.put("capacity", NormAttr.ofNumeric("capacity", "100nF", new BigDecimal("1e-7"), "F", "REGEX"));
        customerAttrs.put("voltage", NormAttr.ofNumeric("voltage", "50V", new BigDecimal("50"), "V", "REGEX"));
        customerAttrs.put("tolerance", NormAttr.ofText("tolerance", "±5%", "J", "ALIAS"));
        when(parameterExtractor.extractDeterministic("100nF 50V ±5% 0603", "0603")).thenReturn(customerAttrs);

        MaterialParamNormDO mp1 = new MaterialParamNormDO();
        mp1.setAttributeCode("capacity");
        mp1.setNormNumber(new BigDecimal("1e-7"));

        MaterialParamNormDO mp2 = new MaterialParamNormDO();
        mp2.setAttributeCode("voltage");
        mp2.setNormNumber(new BigDecimal("50"));

        MaterialParamNormDO mp3 = new MaterialParamNormDO();
        mp3.setAttributeCode("tolerance");
        mp3.setNormText("K"); // customer J vs material K → soft mismatch

        when(paramNormMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(mp1, mp2, mp3));
        when(extractionMapper.insert(ArgumentMatchers.any(BomParamExtractionDO.class))).thenReturn(1);
        when(resultMapper.updateById(ArgumentMatchers.any(BomMatchResultDO.class))).thenReturn(1);

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(0, summary.getPassRows());
        assertEquals(1, summary.getWarnRows());
    }

    @Test
    void greenRow_noProfile_skip() {
        BomMatchResultDO row = makeGreenRow("R4", "MAT004", "some part");
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(row));
        when(masterMapper.selectById("MAT004")).thenReturn(makeMaster("MAT004", "99999999"));
        when(profileMapper.selectById("99999999")).thenReturn(null);

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(1, summary.getSkippedRows());
        assertEquals(0, summary.getCheckedRows());
    }

    @Test
    void greenRow_noParams_skip() {
        BomMatchResultDO row = makeGreenRow("R5", "MAT005", "PCB assembly label");
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(row));
        when(masterMapper.selectById("MAT005")).thenReturn(makeMaster("MAT005", "11060201"));
        when(profileMapper.selectById("11060201")).thenReturn(makeProfile("11060201"));
        when(parameterExtractor.extractDeterministic("PCB assembly label", "0603")).thenReturn(Map.of());

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(1, summary.getSkippedRows());
    }

    @Test
    void crossCheck_noGreenRows() {
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of());

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(0, summary.getTotalGreenRows());
        assertEquals(0, summary.getCheckedRows());
    }

    @Test
    void crossCheck_summary_counts() {
        // 2 green rows: one pass, one skip (no master)
        BomMatchResultDO row1 = makeGreenRow("R6", "MAT006", "100nF 50V 0603");
        BomMatchResultDO row2 = makeGreenRow("R7", "MAT007", "100nF 50V 0603");
        row2.setId(2L);
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(row1, row2));

        // row1: has master + profile + params → PASS
        when(masterMapper.selectById("MAT006")).thenReturn(makeMaster("MAT006", "11060201"));
        when(profileMapper.selectById("11060201")).thenReturn(makeProfile("11060201"));

        Map<String, NormAttr> attrs = new LinkedHashMap<>();
        attrs.put("capacity", NormAttr.ofNumeric("capacity", "100nF", new BigDecimal("1e-7"), "F", "REGEX"));
        attrs.put("voltage", NormAttr.ofNumeric("voltage", "50V", new BigDecimal("50"), "V", "REGEX"));
        when(parameterExtractor.extractDeterministic("100nF 50V 0603", "0603")).thenReturn(attrs);

        MaterialParamNormDO mp1 = new MaterialParamNormDO();
        mp1.setAttributeCode("capacity"); mp1.setNormNumber(new BigDecimal("1e-7"));
        MaterialParamNormDO mp2 = new MaterialParamNormDO();
        mp2.setAttributeCode("voltage"); mp2.setNormNumber(new BigDecimal("50"));
        when(paramNormMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(mp1, mp2));

        // row2: no master → SKIPPED
        when(masterMapper.selectById("MAT007")).thenReturn(null);

        when(extractionMapper.insert(ArgumentMatchers.any(BomParamExtractionDO.class))).thenReturn(1);
        when(resultMapper.updateById(ArgumentMatchers.any(BomMatchResultDO.class))).thenReturn(1);

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(2, summary.getTotalGreenRows());
        assertEquals(1, summary.getCheckedRows());
        assertEquals(1, summary.getPassRows());
        assertEquals(1, summary.getSkippedRows());
    }

    @Test
    void greenRow_noMaterial_skip() {
        BomMatchResultDO row = makeGreenRow("R8", null, "100nF");
        when(resultMapper.selectList(ArgumentMatchers.any())).thenReturn(List.of(row));
        when(resultMapper.updateById(ArgumentMatchers.any(BomMatchResultDO.class))).thenReturn(1);

        CrossValidator.CrossCheckSummary summary = crossValidator.crossCheck(100L);

        assertEquals(1, summary.getSkippedRows());
    }
}
