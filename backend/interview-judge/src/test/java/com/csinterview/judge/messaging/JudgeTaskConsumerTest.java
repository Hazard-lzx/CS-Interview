package com.csinterview.judge.messaging;

import com.csinterview.common.config.InternalTokenProperties;
import com.csinterview.common.pojo.judge.entity.JudgeTask;
import com.csinterview.judge.core.JudgeEngine;
import com.csinterview.judge.feign.QuestionInternalClient;
import com.csinterview.judge.mapper.JudgeTaskMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.Acknowledgment;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JudgeTaskConsumerTest {

    @Mock
    private JudgeTaskMapper taskMapper;

    @Mock
    private JudgeEngine judgeEngine;

    @Mock
    private QuestionInternalClient questionClient;

    @Mock
    private JudgeResultProducer resultProducer;

    @Mock
    private Acknowledgment acknowledgment;

    @Test
    void resultPublishFailureKeepsTaskMessageUnacknowledged() {
        JudgeTask task = new JudgeTask();
        task.setId(10L);
        task.setStatus(JudgeTask.STATUS_FINISHED);
        task.setSubmissionNo("S-10");
        task.setUserId(7L);
        task.setQuestionId(20L);
        task.setResult("AC");
        when(taskMapper.selectById(10L)).thenReturn(task);
        doThrow(new IllegalStateException("broker unavailable"))
                .when(resultProducer).sendResult(any());

        ObjectMapper objectMapper = new ObjectMapper();
        InternalTokenProperties internalToken = new InternalTokenProperties();
        internalToken.setToken("test");
        JudgeTaskConsumer consumer = new JudgeTaskConsumer(
                taskMapper, judgeEngine, questionClient, resultProducer, objectMapper, internalToken);

        assertThrows(IllegalStateException.class,
                () -> consumer.onTaskSubmit("{\"taskId\":10}", acknowledgment));

        verify(acknowledgment, never()).acknowledge();
    }
}
