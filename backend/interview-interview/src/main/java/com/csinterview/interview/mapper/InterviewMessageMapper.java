package com.csinterview.interview.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.interview.entity.InterviewMessage;
import org.apache.ibatis.annotations.Mapper;

/**
 * 面试消息流水
 */
@Mapper
public interface InterviewMessageMapper extends BaseMapper<InterviewMessage> {
}
