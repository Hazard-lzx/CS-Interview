package com.csinterview.question.service;

import com.csinterview.common.pojo.question.dto.QuizSubmitObjectiveDTO;
import com.csinterview.common.pojo.question.entity.Question;
import com.csinterview.common.pojo.question.entity.QuestionOption;
import com.csinterview.common.pojo.question.entity.QuizRecord;
import com.csinterview.common.pojo.question.vo.ObjectiveSubmitVO;
import com.csinterview.question.mapper.QuestionMapper;
import com.csinterview.question.mapper.QuestionOptionMapper;
import com.csinterview.question.mapper.QuizRecordMapper;
import com.csinterview.question.messaging.QuizMessageProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuizServiceTest {

    @Mock
    private QuestionMapper questionMapper;
    @Mock
    private QuestionOptionMapper optionMapper;
    @Mock
    private QuizRecordMapper quizRecordMapper;
    @Mock
    private WrongBookService wrongBookService;
    @Mock
    private QuizMessageProducer messageProducer;

    private QuizService service;

    @BeforeEach
    void setUp() {
        service = new QuizService(questionMapper, optionMapper, quizRecordMapper,
                wrongBookService, messageProducer, new ObjectMapper());
    }

    @Test
    void repeatedObjectiveSubmissionReturnsOriginalRecordWithoutSideEffects() {
        Question question = new Question();
        question.setId(5L);
        question.setType(1);
        question.setStatus(1);
        question.setAnalysis("analysis");
        QuestionOption option = new QuestionOption();
        option.setQuestionId(5L);
        option.setOptionKey("A");
        option.setIsCorrect(1);
        QuizRecord existing = new QuizRecord();
        existing.setId(9L);
        existing.setUserId(7L);
        existing.setQuestionId(5L);
        existing.setAnswerContent("A");
        existing.setIsCorrect(1);
        existing.setClientRequestId("request-1");
        when(questionMapper.selectById(5L)).thenReturn(question);
        when(optionMapper.selectList(any())).thenReturn(List.of(option));
        when(quizRecordMapper.selectOne(any())).thenReturn(existing);
        QuizSubmitObjectiveDTO dto = new QuizSubmitObjectiveDTO();
        dto.setQuestionId(5L);
        dto.setOptionKey("a");
        dto.setClientRequestId("request-1");

        ObjectiveSubmitVO result = service.submitObjective(7L, dto);

        assertEquals(9L, result.getRecordId());
        assertTrue(result.getIsCorrect());
        verify(quizRecordMapper, never()).insert(any());
        verifyNoInteractions(wrongBookService, messageProducer);
    }
}
