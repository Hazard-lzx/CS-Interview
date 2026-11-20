package com.csinterview.common.pojo.interview.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建面试会话请求（03 文档 §4.1）
 */
@Data
public class InterviewCreateDTO {

    @NotBlank
    @Pattern(regexp = "backend|frontend|algorithm|test_ops|common",
            message = "positionType 仅支持 backend/frontend/algorithm/test_ops/common")
    private String positionType;

    /** technical技术面/bagu八股面/project项目面/hr HR面 */
    @Pattern(regexp = "technical|bagu|project|hr",
            message = "interviewType 仅支持 technical/bagu/project/hr")
    private String interviewType = "technical";

    @Min(1)
    @Max(3)
    private Integer difficulty = 2;

    /** 计划提问数（含算法题 1 道，若启用） */
    @Min(1)
    @Max(10)
    private Integer questionCount = 5;

    /** 简历驱动出题开关（M7 保留字段，一律不启用，M11 联动） */
    private Boolean resumeEnabled = false;

    private ConfigDTO config = new ConfigDTO();

    /**
     * 面试可选项
     */
    @Data
    public static class ConfigDTO {

        /** 是否含算法手撕环节（占 1 道题） */
        private Boolean codingEnabled = true;

        /** 每题最大追问深度 */
        @Min(0)
        @Max(5)
        private Integer followupMax = 2;
    }
}
