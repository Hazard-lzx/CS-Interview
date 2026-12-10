package com.csinterview.question.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.question.entity.MasterySnapshot;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识点掌握度（question 组卷弱项优先只读，写入方在 plan 域）。
 *
 * <p>合并单体后 plan 域也复用本 Mapper，不再保留同名副本，
 * 避免 @MapperScan 生成同名 Bean（masterySnapshotMapper）。</p>
 */
@Mapper
public interface MasterySnapshotMapper extends BaseMapper<MasterySnapshot> {
}
