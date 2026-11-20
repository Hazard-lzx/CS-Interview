package com.csinterview.common.pojo.question.vo;

import lombok.Data;

/**
 * LeetCode 风格判题元数据（单语言）。
 *
 * <p>拼接契约：完整源码 = preludeCode + 用户代码 + driverCode。
 * 用户只提交 class Solution 核心代码，判题侧自动补 import、
 * 数据结构定义与读 stdin/打印 stdout 的驱动。</p>
 */
@Data
public class CodeMetaVO {

    /** 文件头拼接块：java=import 注入；python3=import+数据结构类定义（注解求值需先于用户代码）；javascript=空串 */
    private String preludeCode;

    /** 文件尾拼接块：读 stdin→构造入参→调用户方法→按约定格式打印（java 含 public class Main 与数据结构定义） */
    private String driverCode;

    /** 前端编辑器默认骨架（LeetCode 风格，仅用户代码部分） */
    private String starterCode;
}
