package com.csinterview.interview.messaging;

import com.csinterview.common.pojo.interview.entity.InterviewReport;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportMessageProducerTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private InterviewReportMapper reportMapper;

    private ReportMessageProducer producer;

    @BeforeEach
    void setUp() {
        producer = new ReportMessageProducer(kafkaTemplate, new ObjectMapper(), reportMapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void marksDispatchedOnlyAfterKafkaAcknowledges() throws Exception {
        CompletableFuture<SendResult<String, String>> future =
                org.mockito.Mockito.mock(CompletableFuture.class);
        when(kafkaTemplate.send(
                eq(ReportMessageProducer.TOPIC_REPORT_GENERATE), eq("10"), anyString()))
                .thenReturn(future);
        when(future.get(10L, TimeUnit.SECONDS)).thenReturn(null);

        producer.sendReportGenerate(10L, 7L, "interview-10");

        verify(reportMapper).markGenerationDispatched(eq(10L), any(LocalDateTime.class));
        verify(reportMapper, never()).markGenerationDispatchFailed(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsRequestPendingWhenKafkaFails() throws Exception {
        CompletableFuture<SendResult<String, String>> future =
                org.mockito.Mockito.mock(CompletableFuture.class);
        when(kafkaTemplate.send(
                eq(ReportMessageProducer.TOPIC_REPORT_GENERATE), eq("10"), anyString()))
                .thenReturn(future);
        doThrow(new ExecutionException("broker down", new RuntimeException()))
                .when(future).get(10L, TimeUnit.SECONDS);

        producer.sendReportGenerate(10L, 7L, "interview-10");

        verify(reportMapper).markGenerationDispatchFailed(
                eq(10L), any(LocalDateTime.class));
        verify(reportMapper, never()).markGenerationDispatched(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void relayScansAndRepublishesPendingRowsAfterRestart() throws Exception {
        InterviewReport report = new InterviewReport();
        report.setSessionId(10L);
        report.setUserId(7L);
        report.setGenerationDispatchAttempts(2);
        when(reportMapper.selectPendingGenerationDispatches(
                any(LocalDateTime.class), anyInt())).thenReturn(List.of(report));
        CompletableFuture<SendResult<String, String>> future =
                org.mockito.Mockito.mock(CompletableFuture.class);
        when(kafkaTemplate.send(
                eq(ReportMessageProducer.TOPIC_REPORT_GENERATE), eq("10"), anyString()))
                .thenReturn(future);
        when(future.get(10L, TimeUnit.SECONDS)).thenReturn(null);

        producer.relayPendingReports();

        verify(kafkaTemplate).send(
                eq(ReportMessageProducer.TOPIC_REPORT_GENERATE), eq("10"), anyString());
        verify(reportMapper).markGenerationDispatched(eq(10L), any(LocalDateTime.class));
    }
}
