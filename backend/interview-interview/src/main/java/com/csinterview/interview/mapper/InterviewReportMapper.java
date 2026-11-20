package com.csinterview.interview.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.interview.entity.InterviewReport;
import org.apache.ibatis.annotations.Mapper;

/**
 * 面试报告
 */
@Mapper
public interface InterviewReportMapper extends BaseMapper<InterviewReport> {
}
