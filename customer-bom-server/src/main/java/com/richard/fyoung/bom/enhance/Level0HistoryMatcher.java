package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomMatchCandidateDO;
import com.richard.fyoung.bom.domain.entity.BomMatchHistoryDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomMatchCandidateMapper;
import com.richard.fyoung.bom.mapper.BomMatchHistoryMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

/**
 * 第 0 级：历史确认复用。
 * <p>查询 {@code bom_match_history} 表，对 ASSEMBLING 产出的 GRAY 行进行历史匹配。
 * 三级递降查找：客户物料编码（GREEN）→ MPN（GREEN）→ 描述哈希（YELLOW）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Level0HistoryMatcher {

    private final BomMatchHistoryMapper historyMapper;
    private final BomMatchResultMapper resultMapper;
    private final BomMatchCandidateMapper candidateMapper;
    private final MpnNormEnhancer mpnNormEnhancer;

    /**
     * 对任务中所有 GRAY（未匹配）行执行 Level 0 历史匹配。
     *
     * @param jobId        任务 ID
     * @param customerCode 客户编码
     * @return 匹配统计
     */
    public HistoryMatchSummary matchFromHistory(Long jobId, String customerCode) {
        HistoryMatchSummary summary = new HistoryMatchSummary();

        List<BomMatchResultDO> grayResults = resultMapper.selectList(
            new LambdaQueryWrapper<BomMatchResultDO>()
                .eq(BomMatchResultDO::getJobId, jobId)
                .eq(BomMatchResultDO::getMatchStatus, 0));

        summary.setTotalGrayRows(grayResults.size());
        if (grayResults.isEmpty()) {
            return summary;
        }

        for (BomMatchResultDO result : grayResults) {
            BomMatchHistoryDO history = null;
            String matchBy = null;

            // 优先级 1: 客户物料编码（精确 → GREEN）
            if (StringUtils.hasText(result.getCustMaterialNo())) {
                history = findByCustMaterialNo(customerCode, result.getCustMaterialNo());
                if (history != null) matchBy = "CUST_NO";
            }

            // 优先级 2: MPN（精确 → GREEN）
            if (history == null && StringUtils.hasText(result.getMpnA())) {
                history = findByMpnNorm(customerCode, normalizeMpn(result.getMpnA()));
                if (history != null) matchBy = "MPN";
            }

            // 优先级 3: 描述+封装哈希（模糊 → YELLOW）
            if (history == null && StringUtils.hasText(result.getDescription())) {
                String descHash = computeDescHash(result.getDescription(), result.getWrapper());
                history = findByDescHash(customerCode, descHash);
                if (history != null) matchBy = "DESC";
            }

            if (history != null) {
                writeCandidateAndUpdateResult(jobId, result, history, matchBy);
                summary.setMatchedByHistory(summary.getMatchedByHistory() + 1);
                switch (matchBy) {
                    case "CUST_NO" -> summary.setMatchedByCustNo(summary.getMatchedByCustNo() + 1);
                    case "MPN"     -> summary.setMatchedByMpn(summary.getMatchedByMpn() + 1);
                    case "DESC"    -> summary.setMatchedByDesc(summary.getMatchedByDesc() + 1);
                }
            }
        }

        log.info("Level 0 history match for job: total={}, matched={} (custNo={}, mpn={}, desc={})",
            summary.getTotalGrayRows(), summary.getMatchedByHistory(),
            summary.getMatchedByCustNo(), summary.getMatchedByMpn(), summary.getMatchedByDesc());

        return summary;
    }

    private void writeCandidateAndUpdateResult(Long jobId, BomMatchResultDO result,
            BomMatchHistoryDO history, String matchBy) {
        // 写候选
        BomMatchCandidateDO candidate = new BomMatchCandidateDO();
        candidate.setTenantId(result.getTenantId());
        candidate.setJobId(jobId);
        candidate.setExtRowId(result.getExtRowId());
        candidate.setMaterialCode(history.getMaterialCode());
        candidate.setSource("HISTORY");
        candidate.setSourceDetail("{\"history_id\":" + history.getId()
            + ",\"by\":\"" + matchBy + "\""
            + ",\"decision\":\"" + history.getDecision() + "\"}");
        candidate.setBaseScore(new BigDecimal(100));
        candidate.setCreatedAt(LocalDateTime.now());
        candidateMapper.insert(candidate);

        // 更新结果行
        result.setMaterialCode(history.getMaterialCode());
        result.setCandidateId(candidate.getId());
        result.setSource("HISTORY");
        result.setMatchStatus(1);

        if ("DESC".equals(matchBy)) {
            result.setRiskLevel("YELLOW");
            result.setReasonCodes("[\"R_HIST_DESC\"]");
            result.setReasonText("历史描述匹配（请确认）: " + history.getDecision());
        } else {
            result.setRiskLevel("GREEN");
            String code = "CUST_NO".equals(matchBy) ? "R_HIST" : "R_HIST_MPN";
            result.setReasonCodes("[\"" + code + "\"]");
            result.setReasonText("历史确认复用: " + history.getDecision());
        }
        resultMapper.updateById(result);
    }

    // ==================== 查询方法 ====================

    private BomMatchHistoryDO findByCustMaterialNo(String customerCode, String custMaterialNo) {
        return historyMapper.selectOne(
            new LambdaQueryWrapper<BomMatchHistoryDO>()
                .eq(BomMatchHistoryDO::getCustomerCode, customerCode)
                .eq(BomMatchHistoryDO::getCustMaterialNo, custMaterialNo)
                .eq(BomMatchHistoryDO::getIsValid, true)
                .orderByDesc(BomMatchHistoryDO::getConfirmedAt)
                .last("LIMIT 1"));
    }

    private BomMatchHistoryDO findByMpnNorm(String customerCode, String mpnNorm) {
        return historyMapper.selectOne(
            new LambdaQueryWrapper<BomMatchHistoryDO>()
                .eq(BomMatchHistoryDO::getCustomerCode, customerCode)
                .eq(BomMatchHistoryDO::getMpnNorm, mpnNorm)
                .eq(BomMatchHistoryDO::getIsValid, true)
                .orderByDesc(BomMatchHistoryDO::getConfirmedAt)
                .last("LIMIT 1"));
    }

    private BomMatchHistoryDO findByDescHash(String customerCode, String descHash) {
        return historyMapper.selectOne(
            new LambdaQueryWrapper<BomMatchHistoryDO>()
                .eq(BomMatchHistoryDO::getCustomerCode, customerCode)
                .eq(BomMatchHistoryDO::getDescHash, descHash)
                .eq(BomMatchHistoryDO::getIsValid, true)
                .orderByDesc(BomMatchHistoryDO::getConfirmedAt)
                .last("LIMIT 1"));
    }

    // ==================== 工具方法 ====================

    /**
     * 计算描述+封装归一化哈希。
     * SHA-1(normalize(description) + "|" + normalize(wrapper))
     */
    public static String computeDescHash(String description, String wrapper) {
        String norm = normalize(description) + "|" + normalize(wrapper);
        return sha1(norm);
    }

    /** MPN 归一化，委托 MpnNormEnhancer 执行后缀清理 + 别名归一。 */
    String normalizeMpn(String mpn) {
        return mpnNormEnhancer.normalizeMpn(mpn);
    }

    static String normalize(String s) {
        return s == null ? "" : s.strip().toLowerCase().replaceAll("\\s+", " ");
    }

    static String sha1(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ==================== 返回值 ====================

    @Data
    public static class HistoryMatchSummary {
        private int totalGrayRows;
        private int matchedByHistory;
        private int matchedByCustNo;
        private int matchedByMpn;
        private int matchedByDesc;
    }
}
