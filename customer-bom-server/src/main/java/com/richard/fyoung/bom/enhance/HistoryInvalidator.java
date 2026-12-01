package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.richard.fyoung.bom.domain.entity.BomMatchHistoryDO;
import com.richard.fyoung.bom.mapper.BomMatchHistoryMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 历史记录失效管理。
 * <p>物料状态变更（如 AP → DISCONT）或管理员手动操作时，
 * 将对应的历史记录标记为 {@code is_valid=false}，
 * 使其不再被 {@link Level0HistoryMatcher} 匹配。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HistoryInvalidator {

    private final BomMatchHistoryMapper historyMapper;

    /**
     * 手动失效单条历史记录。
     */
    public void invalidate(Long historyId, String reason) {
        BomMatchHistoryDO history = historyMapper.selectById(historyId);
        if (history != null && Boolean.TRUE.equals(history.getIsValid())) {
            history.setIsValid(false);
            history.setInvalidReason(reason);
            historyMapper.updateById(history);
            log.info("History {} invalidated: {}", historyId, reason);
        }
    }

    /**
     * 批量失效：给定一批物料编码，把对应历史记录标记为无效。
     * <p>典型场景：物料状态从 AP → DISCONT，历史记录不应再被复用。</p>
     *
     * @param materialCodes 要失效的物料编码列表
     * @param reason        失效原因
     * @return 受影响的记录数
     */
    public int invalidateByMaterialCodes(List<String> materialCodes, String reason) {
        if (materialCodes == null || materialCodes.isEmpty()) return 0;
        int affected = historyMapper.update(null,
            new LambdaUpdateWrapper<BomMatchHistoryDO>()
                .in(BomMatchHistoryDO::getMaterialCode, materialCodes)
                .eq(BomMatchHistoryDO::getIsValid, true)
                .set(BomMatchHistoryDO::getIsValid, false)
                .set(BomMatchHistoryDO::getInvalidReason, reason));
        log.info("Batch invalidated {} history records for {} material codes: {}",
            affected, materialCodes.size(), reason);
        return affected;
    }
}
