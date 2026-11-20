package com.csinterview.question.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.question.entity.MasterySnapshot;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识点掌握度（组卷弱项优先只读，写入方在 plan 服务）
 */
@Mapper
public interface MasterySnapshotMapper extends BaseMapper<MasterySnapshot> {
}
