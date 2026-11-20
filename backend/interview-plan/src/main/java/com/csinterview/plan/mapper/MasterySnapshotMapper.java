package com.csinterview.plan.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.question.entity.MasterySnapshot;

/**
 * 掌握度快照 Mapper（M9，plan 服务为唯一写入方；
 * question 服务组卷弱项优先只读，用自己的 Mapper）。
 */
public interface MasterySnapshotMapper extends BaseMapper<MasterySnapshot> {
}
