package com.csinterview.interview.service;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.interview.dto.CodeSubmitDTO;
import com.csinterview.common.pojo.interview.entity.InterviewMessage;
import com.csinterview.common.pojo.interview.entity.InterviewSession;
import com.csinterview.common.pojo.judge.event.JudgeResultEvent;
import com.csinterview.interview.client.AiInterviewClient;
import com.csinterview.interview.client.JudgeSubmitClient;
import com.csinterview.interview.mapper.InterviewMessageMapper;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.csinterview.interview.mapper.InterviewSessionMapper;
import com.csinterview.interview.messaging.ReportMessageProducer;
import com.csinterview.interview.support.SseEmitterManager;
import com.csinterview.user.service.ApiKeyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InterviewStreamServiceIdempotencyTest {

    @Mock
    private InterviewSessionService sessionService;
    @Mock
    private InterviewSessionMapper sessionMapper;
    @Mock
    private InterviewMessageMapper messageMapper;
    @Mock
    private InterviewReportMapper reportMapper;
    @Mock
    private AiInterviewClient aiClient;
    @Mock
    private ApiKeyService apiKeyService;
    @Mock
    private SseEmitterManager emitterManager;
    @Mock
    private JudgeSubmitClient judgeSubmitClient;
    @Mock
    private ReportMessageProducer reportProducer;

    private InterviewStreamService service;

    @BeforeEach
    void setUp() {
        service = new InterviewStreamService(
                sessionService, sessionMapper, messageMapper, reportMapper,
                aiClient, apiKeyService, emitterManager, new ObjectMapper(),
                judgeSubmitClient, reportProducer);
    }

    @Test
    void completedRequestIsReturnedWithoutDuplicateInsertOrDispatch() {
        when(sessionService.requireOwned(7L, 30L)).thenReturn(runningSession());
        when(messageMapper.selectOne(any())).thenReturn(
                userMessage("request-1", "回答内容", "COMPLETED"));

        assertEquals(91L, service.sendMessage(7L, 30L, "request-1", "回答内容"));

        verify(messageMapper, never()).insert(any());
        verify(aiClient, never()).message(anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void reusingRequestIdForDifferentContentIsRejected() {
        when(sessionService.requireOwned(7L, 30L)).thenReturn(runningSession());
        when(messageMapper.selectOne(any())).thenReturn(
                userMessage("request-1", "原回答", "COMPLETED"));

        assertThrows(BizException.class,
                () -> service.sendMessage(7L, 30L, "request-1", "另一条回答"));

        verify(messageMapper, never()).insert(any());
    }

    @Test
    void repeatedCodeSubmitReturnsBeforeCreatingAnotherJudgeTask() {
        when(sessionService.requireOwned(7L, 30L)).thenReturn(runningSession());
        InterviewMessage existing = userMessage("code-request-1", "code summary", "COMPLETED");
        existing.setMeta("""
                {"type":"code_submit","language":"java","code":"class Main {}","questionId":20}
                """);
        when(messageMapper.selectOne(any())).thenReturn(existing);
        CodeSubmitDTO dto = new CodeSubmitDTO();
        dto.setRequestId("code-request-1");
        dto.setAction("submit");
        dto.setQuestionId(20L);
        dto.setLanguage("java");
        dto.setCode("class Main {}");

        service.codeSubmit(7L, 30L, dto);

        verify(judgeSubmitClient, never()).submit(any(), anyLong());
        verify(messageMapper, never()).insert(any());
        verify(emitterManager, never()).send(anyLong(), anyString(), any());
    }

    @Test
    void missingCodeSubmitDoesNotEmitJudgeUpdateOrDriveAi() {
        when(sessionMapper.selectById(30L)).thenReturn(runningSession());
        when(messageMapper.selectOne(any())).thenReturn(null);
        JudgeResultEvent event = new JudgeResultEvent();
        event.setSessionId(30L);
        event.setUserId(7L);
        event.setSubmissionNo("S-10");
        event.setStatus("FINISHED");
        event.setResult("AC");

        service.resumeWithJudgeResult(event);

        verifyNoInteractions(emitterManager);
        verify(aiClient, never()).codeResult(anyString(), any(), any(), anyLong());
        verify(messageMapper, never()).updateById(any());
    }

    private InterviewSession runningSession() {
        InterviewSession session = new InterviewSession();
        session.setId(30L);
        session.setUserId(7L);
        session.setThreadId("interview-30");
        session.setStatus(InterviewSessionService.STATUS_RUNNING);
        session.setCurrentStage("bagu");
        return session;
    }

    private InterviewMessage userMessage(String requestId, String content, String status) {
        InterviewMessage message = new InterviewMessage();
        message.setId(91L);
        message.setSessionId(30L);
        message.setRole(1);
        message.setClientRequestId(requestId);
        message.setContent(content);
        message.setDispatchStatus(status);
        return message;
    }
}
