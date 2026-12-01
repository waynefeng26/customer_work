package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.MaterialParamNormDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

@Mapper
public interface MaterialParamNormMapper extends BaseMapper<MaterialParamNormDO> {

    /**
     * 按 L4 + 单个硬约束属性查询满足条件的物料编码集合。
     * 数值属性用浮点容差 1e-6；文本属性用精确匹配。
     */
    @Select("""
        SELECT DISTINCT p.material_code
        FROM material_param_norm p
        JOIN material_master_mirror m ON m.material_code = p.material_code
        WHERE p.level4_code = #{l4Code}
          AND p.attribute_code = #{attrCode}
          AND m.status IN (${statusIn})
          AND LEFT(m.material_code, 2) = #{deptPrefix}
          AND (
            (#{normNumber} IS NOT NULL
             AND p.norm_number BETWEEN #{normNumber} * (1 - 1e-6) AND #{normNumber} * (1 + 1e-6))
            OR
            (#{normNumber} IS NULL AND p.norm_text = #{normText})
          )
        """)
    List<String> selectMaterialsByAttr(
            @Param("l4Code") String l4Code,
            @Param("attrCode") String attrCode,
            @Param("normNumber") BigDecimal normNumber,
            @Param("normText") String normText,
            @Param("statusIn") String statusIn,
            @Param("deptPrefix") String deptPrefix);
}
