package com.richard.fyoung.bom.enhance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomMaterialCategoryDO;
import com.richard.fyoung.bom.mapper.BomMaterialCategoryMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 物料四级分类树查询服务。
 * <p>数据由 ETL 从 PG material_classification 同步到 bom_material_category。
 * 本服务提供内存缓存（启动时加载 + 1 小时 TTL），避免频繁查库。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MaterialCategoryService {

    private final BomMaterialCategoryMapper categoryMapper;
    private final BomProperties bomProperties;

    private volatile Map<String, String> level1OptionsCache;
    private volatile Map<String, Map<String, String>> l4ByL1Cache;
    private volatile long cacheLoadedAt;
    private static final long CACHE_TTL_MS = 3600_000;

    @PostConstruct
    void init() {
        refreshCache();
    }

    /** 获取有效 L1 列表（code → name），按配置范围过滤。 */
    public Map<String, String> getLevel1Options() {
        ensureCache();
        return level1OptionsCache;
    }

    /** 获取指定 L1 下的所有 L4（code → name）。 */
    public Map<String, String> getLevel4ByLevel1(String level1Code) {
        ensureCache();
        return l4ByL1Cache.getOrDefault(level1Code, Map.of());
    }

    /** 判断 level1Code 是否在 BOM 处理范围内。 */
    public boolean isInScope(String level1Code) {
        if (level1Code == null) return false;
        Set<String> scope = bomProperties.getJev().getL1Scope();
        Set<String> exclude = bomProperties.getJev().getL1Exclude();
        return scope.contains(level1Code) && !exclude.contains(level1Code);
    }

    /** 获取 L4 详情。 */
    public BomMaterialCategoryDO getLevel4Detail(String level4Code) {
        return categoryMapper.selectById(level4Code);
    }

    private void ensureCache() {
        if (level1OptionsCache == null || System.currentTimeMillis() - cacheLoadedAt > CACHE_TTL_MS) {
            refreshCache();
        }
    }

    private synchronized void refreshCache() {
        try {
            List<BomMaterialCategoryDO> all = categoryMapper.selectList(
                    new LambdaQueryWrapper<BomMaterialCategoryDO>().orderByAsc(BomMaterialCategoryDO::getLevel4Code));

            Set<String> scope = bomProperties.getJev().getL1Scope();
            Set<String> exclude = bomProperties.getJev().getL1Exclude();

            Map<String, String> l1Options = new LinkedHashMap<>();
            Map<String, Map<String, String>> l4ByL1 = new ConcurrentHashMap<>();

            for (BomMaterialCategoryDO cat : all) {
                String l1 = cat.getLevel1Code();
                if (!scope.contains(l1) || exclude.contains(l1)) continue;

                l1Options.putIfAbsent(l1, cat.getLevel1Name());
                l4ByL1.computeIfAbsent(l1, k -> new LinkedHashMap<>())
                        .put(cat.getLevel4Code(), cat.getLevel4Name());
            }

            this.level1OptionsCache = Collections.unmodifiableMap(l1Options);
            this.l4ByL1Cache = Collections.unmodifiableMap(l4ByL1);
            this.cacheLoadedAt = System.currentTimeMillis();
            log.info("MaterialCategoryService cache refreshed: {} L1, {} total L4",
                    l1Options.size(), all.size());
        } catch (Exception e) {
            log.warn("Failed to refresh category cache, using stale data", e);
            if (level1OptionsCache == null) {
                level1OptionsCache = Map.of();
                l4ByL1Cache = Map.of();
                cacheLoadedAt = System.currentTimeMillis();
            }
        }
    }
}
