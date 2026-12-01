package com.richard.fyoung.bom.enhance;

import com.richard.fyoung.bom.domain.entity.BomMfrAliasDO;
import com.richard.fyoung.bom.domain.entity.BomMpnSuffixRuleDO;
import com.richard.fyoung.bom.mapper.BomMfrAliasMapper;
import com.richard.fyoung.bom.mapper.BomMpnSuffixRuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MpnNormEnhancerTest {

    private MpnNormEnhancer enhancer;

    @BeforeEach
    void setUp() {
        BomMpnSuffixRuleMapper suffixMapper = mock(BomMpnSuffixRuleMapper.class);
        BomMfrAliasMapper aliasMapper = mock(BomMfrAliasMapper.class);

        // 设置后缀规则
        BomMpnSuffixRuleDO genericRule = new BomMpnSuffixRuleDO();
        genericRule.setId(1L);
        genericRule.setManufacturerCode(null);
        genericRule.setSuffixRegex("-TR");
        genericRule.setNote("通用 tape reel 后缀");

        BomMpnSuffixRuleDO mfrRule = new BomMpnSuffixRuleDO();
        mfrRule.setId(2L);
        mfrRule.setManufacturerCode("MURATA");
        mfrRule.setSuffixRegex("#B\\d*");
        mfrRule.setNote("Murata 包装后缀");

        when(suffixMapper.selectList(null)).thenReturn(List.of(genericRule, mfrRule));

        // 设置制造商别名
        BomMfrAliasDO alias1 = new BomMfrAliasDO();
        alias1.setId(1L);
        alias1.setAliasName("SAMSUNG ELECTRO-MECHANICS");
        alias1.setCanonicalName("SAMSUNG");

        BomMfrAliasDO alias2 = new BomMfrAliasDO();
        alias2.setId(2L);
        alias2.setAliasName("TDK CORPORATION");
        alias2.setCanonicalName("TDK");

        when(aliasMapper.selectList(null)).thenReturn(List.of(alias1, alias2));

        enhancer = new MpnNormEnhancer(suffixMapper, aliasMapper);
        enhancer.init();
    }

    @Test
    void basicClean_stripUppercase() {
        assertEquals("ABC123", enhancer.normalizeMpn("  abc123  "));
    }

    @Test
    void basicClean_removeSpaces() {
        assertEquals("ABC123DEF", enhancer.normalizeMpn("ABC 123 DEF"));
    }

    @Test
    void suffixClean_genericRule() {
        assertEquals("GRM188R71C104KA01D", enhancer.normalizeMpn("GRM188R71C104KA01D-TR"));
    }

    @Test
    void suffixClean_mfrSpecific() {
        assertEquals("GRM155R71C103KA01D", enhancer.normalizeMpn("GRM155R71C103KA01D#B2", "MURATA"));
    }

    @Test
    void suffixClean_noMatch() {
        assertEquals("RC0402FR-07100KL", enhancer.normalizeMpn("RC0402FR-07100KL"));
    }

    @Test
    void mfrNorm_aliasApplied() {
        assertEquals("SAMSUNG", enhancer.normalizeMfr("Samsung Electro-Mechanics"));
    }

    @Test
    void mfrNorm_noAlias() {
        assertEquals("YAGEO", enhancer.normalizeMfr("Yageo"));
    }

    @Test
    void mfrNorm_null() {
        assertNull(enhancer.normalizeMfr(null));
    }

    @Test
    void fullNormalize_combined() {
        MpnNormEnhancer.NormResult result = enhancer.normalize("GRM188R71C104KA01D-TR", "Samsung Electro-Mechanics");
        assertEquals("GRM188R71C104KA01D", result.getNormalizedMpn());
        assertEquals("SAMSUNG", result.getNormalizedMfr());
        assertTrue(result.isSuffixCleaned());
        assertTrue(result.isMfrAliasApplied());
        assertEquals("-TR", result.getRemovedSuffix());
    }

    @Test
    void fullNormalize_emptyMpn() {
        MpnNormEnhancer.NormResult result = enhancer.normalize("", null);
        assertEquals("", result.getNormalizedMpn());
        assertFalse(result.isSuffixCleaned());
    }
}
