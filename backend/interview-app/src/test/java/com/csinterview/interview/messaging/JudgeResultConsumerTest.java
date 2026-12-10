package com.csinterview.interview.messaging;

import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.interview.service.InterviewStreamService;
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

@ExtendWith(MockitoExtension.class)
class JudgeResultConsumerTest {

    @Mock
    private InterviewStreamService streamService;

    @Mock
    private Acknowledgment acknowledgment;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void acknowledgesOnlyAfterBusinessWriteSucceeds() throws Exception {
        JudgeResultEvent event = eventWithSession();
        JudgeResultConsumer consumer =
                new JudgeResultConsumer(streamService, objectMapper);

        consumer.onJudgeResult(objectMapper.writeValueAsString(event), acknowledgment);

        verify(streamService).resumeWithJudgeResult(any(JudgeResultEvent.class));
        verify(acknowledgment).acknowledge();
    }

    @Test
    void databaseFailureIsThrownAndOffsetIsNotAcknowledged() throws Exception {
        JudgeResultEvent event = eventWithSession();
        doThrow(new RuntimeException("database unavailable"))
                .when(streamService).resumeWithJudgeResult(any(JudgeResultEvent.class));
        JudgeResultConsumer consumer =
                new JudgeResultConsumer(streamService, objectMapper);

        assertThrows(RuntimeException.class,
                () -> consumer.onJudgeResult(objectMapper.writeValueAsString(event), acknowledgment));

        verify(acknowledgment, never()).acknowledge();
    }

    @Test
    void malformedMessageIsThrownForTheErrorHandlerToRouteToDlq() {
        JudgeResultConsumer consumer =
                new JudgeResultConsumer(streamService, objectMapper);

        assertThrows(IllegalArgumentException.class,
                () -> consumer.onJudgeResult("not-json", acknowledgment));

        verify(acknowledgment, never()).acknowledge();
    }

    private JudgeResultEvent eventWithSession() {
        JudgeResultEvent event = new JudgeResultEvent();
        event.setTaskId(10L);
        event.setSubmissionNo("S-10");
        event.setUserId(7L);
        event.setQuestionId(20L);
        event.setSessionId(30L);
        event.setStatus("FINISHED");
        event.setResult("AC");
        return event;
    }
}
