package com.csinterview.interview.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.interview.entity.InterviewReport;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 面试报告
 */
@Mapper
public interface InterviewReportMapper extends BaseMapper<InterviewReport> {

    /** 扫描尚未被 Kafka 确认、且已到重试时间的报告生成请求 */
    @Select("""
            SELECT *
              FROM interview_report
             WHERE status = 0
               AND generation_dispatched_at IS NULL
               AND generation_next_attempt_at <= #{now}
             ORDER BY generation_next_attempt_at, id
             LIMIT #{limit}
            """)
    List<InterviewReport> selectPendingGenerationDispatches(
            @Param("now") LocalDateTime now, @Param("limit") int limit);

    /** 只有 broker 已确认后才标记投递成功；重复调用不会覆盖首次确认时间 */
    @Update("""
            UPDATE interview_report
               SET generation_dispatched_at = #{now},
                   generation_dispatch_attempts = generation_dispatch_attempts + 1,
                   generation_next_attempt_at = #{now}
             WHERE session_id = #{sessionId}
               AND status = 0
               AND generation_dispatched_at IS NULL
            """)
    int markGenerationDispatched(
            @Param("sessionId") Long sessionId, @Param("now") LocalDateTime now);

    /** 失败保持待投递状态，并记录指数退避时间 */
    @Update("""
            UPDATE interview_report
               SET generation_dispatch_attempts = generation_dispatch_attempts + 1,
                   generation_next_attempt_at = #{nextAttemptAt}
             WHERE session_id = #{sessionId}
               AND status = 0
               AND generation_dispatched_at IS NULL
            """)
    int markGenerationDispatchFailed(
            @Param("sessionId") Long sessionId,
            @Param("nextAttemptAt") LocalDateTime nextAttemptAt);

    /** 用户再次触发失败报告时，把同一报告行重新放回待投递队列 */
    @Update("""
            UPDATE interview_report
               SET status = 0,
                   generation_dispatched_at = NULL,
                   generation_dispatch_attempts = 0,
                   generation_next_attempt_at = #{now}
             WHERE session_id = #{sessionId}
               AND status = 2
            """)
    int requeueGenerationRequest(
            @Param("sessionId") Long sessionId, @Param("now") LocalDateTime now);
}
