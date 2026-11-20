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

    /** 分页查询（status/errorTag 可选过滤） */
    @Select("<script>SELECT * FROM wrong_book WHERE user_id = #{userId} " +
            "<if test='status != null'>AND status = #{status} </if>" +
            "<if test='errorTag != null and errorTag != \"\"'>AND error_tags LIKE CONCAT('%', #{errorTag}, '%') </if>" +
            "ORDER BY last_wrong_at DESC LIMIT #{offset}, #{size}</script>")
    List<WrongBook> selectPage(@Param("userId") Long userId, @Param("status") Integer status,
                               @Param("errorTag") String errorTag,
                               @Param("offset") long offset, @Param("size") int size);

    @Select("<script>SELECT COUNT(*) FROM wrong_book WHERE user_id = #{userId} " +
            "<if test='status != null'>AND status = #{status} </if>" +
            "<if test='errorTag != null and errorTag != \"\"'>AND error_tags LIKE CONCAT('%', #{errorTag}, '%') </if>" +
            "</script>")
    long countPage(@Param("userId") Long userId, @Param("status") Integer status, @Param("errorTag") String errorTag);
}
