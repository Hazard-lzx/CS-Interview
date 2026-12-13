package com.csinterview.interview.service;

import com.csinterview.common.pojo.interview.dto.InternalReportDTO;
import com.csinterview.common.pojo.interview.entity.InterviewReport;
import com.csinterview.interview.mapper.InterviewReportMapper;
import com.csinterview.interview.messaging.BehaviorEventProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InterviewReportServiceTest {

    @Mock
    private InterviewReportMapper reportMapper;

    @Mock
    private BehaviorEventProducer behaviorEventProducer;

    private InterviewReportService service;

    @BeforeEach
    void setUp() {
        service = new InterviewReportService(reportMapper, new ObjectMapper(), behaviorEventProducer);
    }

    @Test
    void failedCallbackWithoutPlaceholderInsertsAllRequiredJsonFields() {
        when(reportMapper.selectOne(any())).thenReturn(null);
        InternalReportDTO dto = new InternalReportDTO();
        dto.setSessionId(30L);
        dto.setUserId(7L);
        dto.setStatus(2);
        dto.setError("model timeout");

        service.saveFromAi(dto);

        ArgumentCaptor<InterviewReport> captor = ArgumentCaptor.forClass(InterviewReport.class);
        verify(reportMapper).insert(captor.capture());
        InterviewReport saved = captor.getValue();
        assertEquals(0, saved.getOverallScore());
        assertEquals("{}", saved.getDimensionScores());
        assertEquals("[]", saved.getStrengths());
        assertEquals("[]", saved.getWeaknesses());
        assertEquals("[]", saved.getSuggestions());
        assertNotNull(saved.getSummary());
    }
}
