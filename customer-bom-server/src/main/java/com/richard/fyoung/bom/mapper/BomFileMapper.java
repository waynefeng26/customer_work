package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BomFileMapper extends BaseMapper<BomFileDO> {
}