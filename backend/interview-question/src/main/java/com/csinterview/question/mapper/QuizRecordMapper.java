package com.csinterview.question.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.question.entity.QuizRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface QuizRecordMapper extends BaseMapper<QuizRecord> {

    @Select("SELECT COUNT(*) FROM quiz_record WHERE question_id = #{questionId}")
    long countByQuestionId(Long questionId);

    /** 我的刷题记录分页（type 过滤需关联 question 表） */
    @Select("<script>SELECT qr.* FROM quiz_record qr " +
            "<if test='type != null'>JOIN question q ON qr.question_id = q.id AND q.type = #{type} </if>" +
            "WHERE qr.user_id = #{userId} " +
            "<if test='start != null'>AND qr.created_at &gt;= #{start} </if>" +
            "<if test='end != null'>AND qr.created_at &lt;= #{end} </if>" +
            "ORDER BY qr.id DESC LIMIT #{offset}, #{size}</script>")
    List<QuizRecord> selectRecordsPage(@Param("userId") Long userId, @Param("type") Integer type,
                                       @Param("start") LocalDateTime start, @Param("end") LocalDateTime end,
                                       @Param("offset") long offset, @Param("size") int size);

    @Select("<script>SELECT COUNT(*) FROM quiz_record qr " +
            "<if test='type != null'>JOIN question q ON qr.question_id = q.id AND q.type = #{type} </if>" +
            "WHERE qr.user_id = #{userId} " +
            "<if test='start != null'>AND qr.created_at &gt;= #{start} </if>" +
            "<if test='end != null'>AND qr.created_at &lt;= #{end} </if>" +
            "</script>")
    long countRecordsPage(@Param("userId") Long userId, @Param("type") Integer type,
                          @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** 总量概览：cnt=总数 ok=答对数 judged=已判定数 days=刷题天数（单行） */
    @Select("SELECT COUNT(*) AS cnt, " +
            "SUM(CASE WHEN is_correct = 1 THEN 1 ELSE 0 END) AS ok, " +
            "SUM(CASE WHEN is_correct IS NOT NULL THEN 1 ELSE 0 END) AS judged, " +
            "COUNT(DISTINCT DATE(created_at)) AS days " +
            "FROM quiz_record WHERE user_id = #{userId}")
    List<Map<String, Object>> selectOverall(@Param("userId") Long userId);

    /** 按日统计：d=日期 cnt=题数 ok=答对数（注意：非 <script> 注解不做 XML 实体解码，须用原生 >=） */
    @Select("SELECT DATE_FORMAT(created_at, '%Y-%m-%d') AS d, COUNT(*) AS cnt, " +
            "SUM(CASE WHEN is_correct = 1 THEN 1 ELSE 0 END) AS ok " +
            "FROM quiz_record WHERE user_id = #{userId} AND created_at >= #{since} " +
            "GROUP BY d ORDER BY d")
    List<Map<String, Object>> selectDailyStats(@Param("userId") Long userId, @Param("since") LocalDateTime since);

    /** 知识点热力（多知识点题在每个挂载知识点各计一次）：kpId/kpName/cnt/ok */
    @Select("SELECT kp.id AS kpId, kp.name AS kpName, COUNT(*) AS cnt, " +
            "SUM(CASE WHEN qr.is_correct = 1 THEN 1 ELSE 0 END) AS ok " +
            "FROM quiz_record qr " +
            "JOIN question_kp qk ON qr.question_id = qk.question_id " +
            "JOIN knowledge_point kp ON qk.kp_id = kp.id " +
            "WHERE qr.user_id = #{userId} AND qr.is_correct IS NOT NULL " +
            "GROUP BY kp.id, kp.name ORDER BY cnt DESC LIMIT 20")
    List<Map<String, Object>> selectKpHeat(@Param("userId") Long userId);
}
