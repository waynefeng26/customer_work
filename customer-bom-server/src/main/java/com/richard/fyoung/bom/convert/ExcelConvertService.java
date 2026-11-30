package com.richard.fyoung.bom.convert;

import java.io.InputStream;

/**
 * 客户 BOM Excel 格式转换服务。
 * <p>负责将客户原始 Excel BOM（任意格式）转换为匹配服务所需的标准模板格式。</p>
 *
 * <h3>背景</h3>
 * <p>现有 BOM 匹配服务 ({@code /bmcustomerbom/bmCustomerBom/add}) 只支持一套固定的
 * 转换模板（ID: {@code c1e57ffbffb34af99e22b794e92c5182}），该模板定义了标准列头：
 * 客户物料编码、客户物料名称、描述/规格、封装、位号、数量、单位、
 * 制造商名称1~10、制造商物料编码1~10 等。</p>
 *
 * <p>不同客户的 BOM Excel 格式差异较大（列名、列顺序、表头行位置均不同），
 * 因此需要一个转换层，将客户原始格式映射到标准模板格式后，再调用匹配服务。</p>
 *
 * <h3>转换流程</h3>
 * <ol>
 *   <li>解析客户 Excel 的列头（{@link #parseHeaders}）</li>
 *   <li>推断列映射关系（AI 或人工确认，{@link #inferColumnMapping}）</li>
 *   <li>按映射关系生成标准格式 Excel（{@link #convert}）</li>
 * </ol>
 *
 * @see com.richard.fyoung.bom.client.BomServiceClient#createCustomerBom
 */
public interface ExcelConvertService {

    /**
     * 解析客户 Excel 的列头信息。
     *
     * @param fileInputStream 客户原始 Excel 输入流
     * @param fileName        文件名（用于识别 xls/xlsx 格式）
     * @return 解析结果，包含 sheet 列表、候选表头行、列名列表
     */
    ExcelParseResult parseHeaders(InputStream fileInputStream, String fileName);

    /**
     * 推断客户列名到标准模板字段的映射关系。
     * <p>优先查找 {@code bom_column_profile} 表中的历史映射模板（按列头签名匹配）；
     * 未命中时调用 LLM 进行 AI 列映射推断。</p>
     *
     * @param customerCode 客户编码（用于查找历史模板）
     * @param parseResult  {@link #parseHeaders} 的输出
     * @return 列映射结果
     */
    ColumnMappingResult inferColumnMapping(String customerCode, ExcelParseResult parseResult);

    /**
     * 根据列映射关系，将客户原始 Excel 转换为标准模板格式。
     *
     * @param fileInputStream 客户原始 Excel 输入流
     * @param fileName        文件名
     * @param mapping         已确认的列映射
     * @return 转换后的标准格式 Excel 字节流
     */
    byte[] convert(InputStream fileInputStream, String fileName, ColumnMappingResult mapping);
}
