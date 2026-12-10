package com.csinterview.interview.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.interview.entity.InterviewSession;
import org.apache.ibatis.annotations.Mapper;

/**
 * 面试会话
 */
@Mapper
public interface InterviewSessionMapper extends BaseMapper<InterviewSession> {
}
