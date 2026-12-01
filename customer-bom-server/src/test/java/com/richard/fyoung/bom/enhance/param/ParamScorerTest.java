package com.richard.fyoung.bom.enhance.param;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.entity.BomL4MatchProfileDO;
import com.richard.fyoung.bom.domain.entity.MaterialMasterMirrorDO;
import com.richard.fyoung.bom.domain.entity.MaterialParamNormDO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ParamScorerTest {

    private ParamScorer scorer;
    private BomL4MatchProfileDO profile;

    @BeforeEach
    void setUp() {
        scorer = new ParamScorer(new ObjectMapper());
        profile = new BomL4MatchProfileDO();
        profile.setLevel4Code("11060201");
        profile.setEnabled(true);
        profile.setHardAttrs("[\"capacity\",\"voltage\"]");
        profile.setSoftAttrs("[\"tolerance\",\"temperatureCharacteristic\"]");
        profile.setSoftWeights("{\"tolerance\":0.4,\"temperatureCharacteristic\":0.6}");
    }

    @Test
    void allHardMatch_base60() {
        Map<String, NormAttr> customerAttrs = Map.of(); // 无软属性
        Map<String, MaterialParamNormDO> materialAttrs = Map.of();
        BigDecimal softScore = scorer.computeSoftScore(customerAttrs, materialAttrs, List.of(), Map.of());
        // 客户未提供任何软属性 → 0.5 × 30 = 15
        assertEquals(0, new BigDecimal("15").compareTo(softScore));
    }

    @Test
    void softMatch_weighted() {
        Map<String, NormAttr> customerAttrs = Map.of(
                "tolerance", NormAttr.ofText("tolerance", "K", "K", "REGEX"));

        MaterialParamNormDO mp = new MaterialParamNormDO();
        mp.setAttributeCode("tolerance");
        mp.setNormText("K");
        Map<String, MaterialParamNormDO> materialAttrs = Map.of("tolerance", mp);

        BigDecimal softScore = scorer.computeSoftScore(customerAttrs, materialAttrs,
                List.of("tolerance", "temperatureCharacteristic"),
                Map.of("tolerance", new BigDecimal("0.4"), "temperatureCharacteristic", new BigDecimal("0.6")));

        // 客户提供了 tolerance（一致=1×0.4），未提供 temperatureCharacteristic（不参与）
        // = 30 × (0.4 × 1) / 0.4 = 30
        assertEquals(0, new BigDecimal("30").compareTo(softScore));
    }

    @Test
    void mfrMatch_plus10() {
        MaterialMasterMirrorDO master = new MaterialMasterMirrorDO();
        master.setManufacturerName("SAMSUNG");
        BigDecimal mfr = scorer.computeMfrScore("Samsung", master);
        assertEquals(0, new BigDecimal("10").compareTo(mfr));
    }

    @Test
    void mfrMismatch_zero() {
        MaterialMasterMirrorDO master = new MaterialMasterMirrorDO();
        master.setManufacturerName("YAGEO");
        BigDecimal mfr = scorer.computeMfrScore("Samsung", master);
        assertEquals(0, BigDecimal.ZERO.compareTo(mfr));
    }

    @Test
    void softMissing_half() {
        Map<String, NormAttr> customerAttrs = Map.of(
                "tolerance", NormAttr.ofText("tolerance", "K", "K", "REGEX"));
        // material 缺失 tolerance
        Map<String, MaterialParamNormDO> materialAttrs = Map.of();

        BigDecimal softScore = scorer.computeSoftScore(customerAttrs, materialAttrs,
                List.of("tolerance"), Map.of("tolerance", BigDecimal.ONE));

        // 物料缺失=0.5 → 30 × (1 × 0.5) / 1 = 15
        assertEquals(0, new BigDecimal("15").compareTo(softScore));
    }

    @Test
    void softMismatch_zero() {
        Map<String, NormAttr> customerAttrs = Map.of(
                "tolerance", NormAttr.ofText("tolerance", "K", "K", "REGEX"));

        MaterialParamNormDO mp = new MaterialParamNormDO();
        mp.setAttributeCode("tolerance");
        mp.setNormText("J");
        Map<String, MaterialParamNormDO> materialAttrs = Map.of("tolerance", mp);

        BigDecimal softScore = scorer.computeSoftScore(customerAttrs, materialAttrs,
                List.of("tolerance"), Map.of("tolerance", BigDecimal.ONE));

        // 不一致=0 → 30 × 0 / 1 = 0
        assertEquals(0, BigDecimal.ZERO.compareTo(softScore));
    }

    @Test
    void equivGroup_sameParams_sameGroup() {
        // 两个候选属性完全相同 → 同一等价组
        Map<String, Map<String, MaterialParamNormDO>> attrsMap = new LinkedHashMap<>();

        MaterialParamNormDO p1 = new MaterialParamNormDO();
        p1.setAttributeCode("tolerance"); p1.setNormText("K");
        attrsMap.put("MAT001", Map.of("tolerance", p1));

        MaterialParamNormDO p2 = new MaterialParamNormDO();
        p2.setAttributeCode("tolerance"); p2.setNormText("K");
        attrsMap.put("MAT002", Map.of("tolerance", p2));

        List<ScoredCandidate> candidates = List.of(
                ScoredCandidate.builder().materialCode("MAT001").score(new BigDecimal("75")).build(),
                ScoredCandidate.builder().materialCode("MAT002").score(new BigDecimal("75")).build());
        List<ScoredCandidate> mutable = new ArrayList<>(candidates);

        scorer.assignEquivGroups(mutable, Map.of(), attrsMap, List.of("tolerance"));

        assertEquals(mutable.get(0).getEquivGroup(), mutable.get(1).getEquivGroup());
    }

    @Test
    void equivGroup_diffParams_diffGroup() {
        Map<String, Map<String, MaterialParamNormDO>> attrsMap = new LinkedHashMap<>();

        MaterialParamNormDO p1 = new MaterialParamNormDO();
        p1.setAttributeCode("tolerance"); p1.setNormText("K");
        attrsMap.put("MAT001", Map.of("tolerance", p1));

        MaterialParamNormDO p2 = new MaterialParamNormDO();
        p2.setAttributeCode("tolerance"); p2.setNormText("J");
        attrsMap.put("MAT002", Map.of("tolerance", p2));

        List<ScoredCandidate> candidates = List.of(
                ScoredCandidate.builder().materialCode("MAT001").score(new BigDecimal("80")).build(),
                ScoredCandidate.builder().materialCode("MAT002").score(new BigDecimal("70")).build());
        List<ScoredCandidate> mutable = new ArrayList<>(candidates);

        scorer.assignEquivGroups(mutable, Map.of(), attrsMap, List.of("tolerance"));

        assertNotEquals(mutable.get(0).getEquivGroup(), mutable.get(1).getEquivGroup());
    }

    @Test
    void hasCloseEquivGroups_true() {
        List<ScoredCandidate> scored = List.of(
                ScoredCandidate.builder().materialCode("A").score(new BigDecimal("85")).equivGroup(1).build(),
                ScoredCandidate.builder().materialCode("B").score(new BigDecimal("80")).equivGroup(2).build());
        assertTrue(scorer.hasCloseEquivGroups(scored), "差5分<10应为close");
    }

    @Test
    void hasCloseEquivGroups_false() {
        List<ScoredCandidate> scored = List.of(
                ScoredCandidate.builder().materialCode("A").score(new BigDecimal("90")).equivGroup(1).build(),
                ScoredCandidate.builder().materialCode("B").score(new BigDecimal("70")).equivGroup(2).build());
        assertFalse(scorer.hasCloseEquivGroups(scored), "差20分>10应不close");
    }
}
