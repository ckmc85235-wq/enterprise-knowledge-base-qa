package com.kb.module.ingestion.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kb.module.ingestion.entity.ParseLog;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ParseLogMapper extends BaseMapper<ParseLog> {
}
