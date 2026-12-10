package com.csinterview.question.es;

import java.util.List;

/**
 * question 索引文档（ES mapping：docker/es/init/question-index.json）
 * type/difficulty/status 为 keyword，存字符串形式
 */
public record QuestionEsDoc(
        Long id,
        String title,
        String content,
        String type,
        String difficulty,
        String positionType,
        List<String> kpNames,
        List<String> kpIds,
        String status,
        Long updatedAt) {
}
