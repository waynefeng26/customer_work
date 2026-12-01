package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchHistoryDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.domain.entity.BomReviewDO;
import com.richard.fyoung.bom.domain.entity.BomReviewLineDO;
import com.richard.fyoung.bom.mapper.BomMatchHistoryMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 审核后历史沉淀：将确认/改选/指定的行写入 {@code bom_match_history}。
 * <p>沉淀的映射关系在下次同客户同物料出现时，由 {@link Level0HistoryMatcher} 自动复用。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HistorySettler {

    private final BomMatchHistoryMapper historyMapper;
    private final BomMatchResultMapper resultMapper;
    private final MpnNormEnhancer mpnNormEnhancer;

    private static final Set<String> SETTLEABLE_DECISIONS =
        Set.of("CONFIRM", "PICK_2", "PICK_3", "SPECIFY");

    /**
     * 执行审核后沉淀。
     *
     * @param job    关联任务
     * @param review 审核提交
     * @param lines  逐行审核结论
     * @return 沉淀的行数
     */
    @Transactional
    public int settle(BomJobDO job, BomReviewDO review, List<BomReviewLineDO> lines) {
        // 幂等：先删除同任务旧记录
        historyMapper.delete(
            new LambdaQueryWrapper<BomMatchHistoryDO>()
                .eq(BomMatchHistoryDO::getJobId, job.getId()));

        int settled = 0;
        for (BomReviewLineDO line : lines) {
            if (!isSettleableDecision(line.getDecision())) continue;

            BomMatchResultDO result = resultMapper.selectById(line.getResultId());
            if (result == null) continue;

            BomMatchHistoryDO history = new BomMatchHistoryDO();
            history.setTenantId(job.getTenantId());
            history.setCustomerCode(job.getCustomerCode());
            history.setRuleType("default");
            history.setCustMaterialNo(result.getCustMaterialNo());
            history.setMpnNorm(normalizeMpn(result.getMpnA()));
            history.setDescHash(Level0HistoryMatcher.computeDescHash(
                result.getDescription(), result.getWrapper()));
            history.setMaterialCode(determineFinalCode(line, result));
            history.setDecision(mapDecision(line.getDecision()));
            history.setOriginalCode(result.getMaterialCode());
            history.setOriginalSource(result.getSource());
            history.setJobId(job.getId());
            history.setReviewerId(review.getReviewerId());
            history.setConfirmedAt(LocalDateTime.now());
            history.setIsValid(true);

            historyMapper.insert(history);
            settled++;
        }

        log.info("History settled for job {}: {} rows", job.getJobUuid(), settled);
        return settled;
    }

    private boolean isSettleableDecision(String decision) {
        return decision != null && SETTLEABLE_DECISIONS.contains(decision);
    }

    /**
     * 确定最终料号：
     * - SPECIFY → 使用指定料号
     * - CONFIRM → 使用当前结果的料号
     * - PICK_2/PICK_3 → 使用指定料号（specifiedCode 存储了选中的候选料号）
     */
    private String determineFinalCode(BomReviewLineDO line, BomMatchResultDO result) {
        if ("SPECIFY".equals(line.getDecision()) || "PICK_2".equals(line.getDecision())
                || "PICK_3".equals(line.getDecision())) {
            return line.getSpecifiedCode() != null ? line.getSpecifiedCode() : result.getMaterialCode();
        }
        return result.getMaterialCode();
    }

    /** 映射审核决策到历史决策 */
    private String mapDecision(String reviewDecision) {
        if ("CONFIRM".equals(reviewDecision)) return "CONFIRM";
        if ("PICK_2".equals(reviewDecision) || "PICK_3".equals(reviewDecision)) return "PICK";
        if ("SPECIFY".equals(reviewDecision)) return "SPECIFY";
        return reviewDecision;
    }

    private String normalizeMpn(String mpn) {
        return mpnNormEnhancer.normalizeMpn(mpn);
    }
}
