package com.csinterview.question.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.question.entity.WrongBook;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface WrongBookMapper extends BaseMapper<WrongBook> {

    /** 答对时自动消灭：待消灭 → 已掌握（不存在或已掌握则无影响） */
    @Update("UPDATE wrong_book SET status = 0 WHERE user_id = #{userId} AND question_id = #{questionId} AND status = 1")
    int eliminateOnCorrect(@Param("userId") Long userId, @Param("questionId") Long questionId);

    /** 分页查询（status/errorTag/kpIds/kpName 可选过滤） */
    @Select("<script>SELECT wb.* FROM wrong_book wb WHERE wb.user_id = #{userId} " +
            "<if test='status != null'>AND wb.status = #{status} </if>" +
            "<if test='errorTag != null and errorTag != \"\"'>AND wb.error_tags LIKE CONCAT('%', #{errorTag}, '%') </if>" +
            "<if test='kpIds != null and kpIds.size() > 0'>AND EXISTS (SELECT 1 FROM question_kp qk WHERE qk.question_id = wb.question_id AND qk.kp_id IN " +
            "<foreach collection='kpIds' item='kid' open='(' separator=',' close=')'>#{kid}</foreach>) </if>" +
            "<if test='kpName != null and kpName != \"\"'>AND EXISTS (SELECT 1 FROM question_kp qk JOIN knowledge_point kp ON kp.id = qk.kp_id " +
            "WHERE qk.question_id = wb.question_id AND kp.name = #{kpName}) </if>" +
            "ORDER BY wb.last_wrong_at DESC LIMIT #{offset}, #{size}</script>")
    List<WrongBook> selectPage(@Param("userId") Long userId, @Param("status") Integer status,
                               @Param("errorTag") String errorTag, @Param("kpIds") List<Long> kpIds,
                               @Param("kpName") String kpName,
                               @Param("offset") long offset, @Param("size") int size);

    @Select("<script>SELECT COUNT(*) FROM wrong_book wb WHERE wb.user_id = #{userId} " +
            "<if test='status != null'>AND wb.status = #{status} </if>" +
            "<if test='errorTag != null and errorTag != \"\"'>AND wb.error_tags LIKE CONCAT('%', #{errorTag}, '%') </if>" +
            "<if test='kpIds != null and kpIds.size() > 0'>AND EXISTS (SELECT 1 FROM question_kp qk WHERE qk.question_id = wb.question_id AND qk.kp_id IN " +
            "<foreach collection='kpIds' item='kid' open='(' separator=',' close=')'>#{kid}</foreach>) </if>" +
            "<if test='kpName != null and kpName != \"\"'>AND EXISTS (SELECT 1 FROM question_kp qk JOIN knowledge_point kp ON kp.id = qk.kp_id " +
            "WHERE qk.question_id = wb.question_id AND kp.name = #{kpName}) </if>" +
            "</script>")
    long countPage(@Param("userId") Long userId, @Param("status") Integer status,
                   @Param("errorTag") String errorTag, @Param("kpIds") List<Long> kpIds,
                   @Param("kpName") String kpName);
}
