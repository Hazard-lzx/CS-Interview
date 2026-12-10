package com.csinterview.question.messaging;

import com.csinterview.question.mapper.QuizRecordMapper;
import com.csinterview.question.service.WrongBookService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.Acknowledgment;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuizEvaluateResultConsumerTest {

    @Mock
    private QuizRecordMapper quizRecordMapper;

    @Mock
    private WrongBookService wrongBookService;

    @Mock
    private QuizMessageProducer messageProducer;

    @Mock
    private Acknowledgment acknowledgment;

    private QuizEvaluateResultConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new QuizEvaluateResultConsumer(
                quizRecordMapper, wrongBookService, messageProducer, new ObjectMapper());
    }

    @Test
    void malformedPayloadIsNotAcknowledged() {
        assertThrows(IllegalArgumentException.class,
                () -> consumer.onResult("not-json", acknowledgment));

        verify(acknowledgment, never()).acknowledge();
    }

    @Test
    void databaseFailureIsNotAcknowledged() {
        when(quizRecordMapper.selectById(1L))
                .thenThrow(new RuntimeException("database unavailable"));

        assertThrows(RuntimeException.class,
                () -> consumer.onResult("{\"evaluationId\":1}", acknowledgment));

        verify(acknowledgment, never()).acknowledge();
    }

    @Test
    void missingRecordIsRetriedInsteadOfSilentlyDropped() {
        when(quizRecordMapper.selectById(1L)).thenReturn(null);

        assertThrows(IllegalStateException.class,
                () -> consumer.onResult("{\"evaluationId\":1}", acknowledgment));

        verify(acknowledgment, never()).acknowledge();
    }

}
