package com.richard.fyoung.bom.domain.dto;

import java.util.List;

/**
 * 通用分页结果。
 *
 * @param records 当前页记录
 * @param total   满足条件的总数
 * @param page    当前页码（从 1 开始）
 * @param size    每页条数
 */
public record PageResult<T>(List<T> records, long total, int page, int size) {
}
