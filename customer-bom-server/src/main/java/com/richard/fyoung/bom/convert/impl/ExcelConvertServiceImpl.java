package com.richard.fyoung.bom.convert.impl;

import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelConvertService;
import com.richard.fyoung.bom.convert.ExcelParseResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;

/**
 * 客户 BOM Excel 格式转换服务实现。
 * <p>P0 阶段为空实现骨架，P1~P2 阶段逐步实现：
 * <ul>
 *   <li>P1：{@link #parseHeaders} — Excel 读取与表头识别</li>
 *   <li>P2：{@link #inferColumnMapping} — 历史模板匹配 + AI 推断</li>
 *   <li>P2：{@link #convert} — 格式转换与标准 Excel 生成</li>
 * </ul>
 * </p>
 */
@Slf4j
@Service
public class ExcelConvertServiceImpl implements ExcelConvertService {

    @Override
    public ExcelParseResult parseHeaders(InputStream fileInputStream, String fileName) {
        // P1 阶段实现：使用 Apache POI 读取 Excel，识别表头行
        throw new UnsupportedOperationException("ExcelConvertService.parseHeaders not implemented yet");
    }

    @Override
    public ColumnMappingResult inferColumnMapping(String customerCode, ExcelParseResult parseResult) {
        // P2 阶段实现：
        // 1. 计算列头签名（SHA-1）
        // 2. 查 bom_column_profile 表匹配历史模板
        // 3. 未命中则调用 LLM 推断（column_mapping prompt）
        throw new UnsupportedOperationException("ExcelConvertService.inferColumnMapping not implemented yet");
    }

    @Override
    public byte[] convert(InputStream fileInputStream, String fileName, ColumnMappingResult mapping) {
        // P2 阶段实现：
        // 1. 按 mapping 读取客户 Excel 数据
        // 2. 写入标准模板格式的新 Excel（POI SXSSFWorkbook）
        // 3. 标准列头：客户物料编码, 客户物料名称, 描述/规格, 封装, 位号, 数量, 单位,
        //    制造商名称1~10, 制造商物料编码1~10, 物料等级, 强制匹配AML
        throw new UnsupportedOperationException("ExcelConvertService.convert not implemented yet");
    }
}
