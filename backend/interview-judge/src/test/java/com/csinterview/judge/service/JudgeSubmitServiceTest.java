package com.csinterview.judge.service;

import com.csinterview.common.config.InternalTokenProperties;
import com.csinterview.common.pojo.judge.entity.JudgeTask;
import com.csinterview.common.pojo.judge.vo.JudgeResultVO;
import com.csinterview.judge.feign.QuestionInternalClient;
import com.csinterview.judge.mapper.JudgeTaskMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JudgeSubmitServiceTest {

    @Mock
    private JudgeTaskMapper taskMapper;

    @Mock
    private QuestionInternalClient questionClient;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private JudgeSubmitService service;

    @BeforeEach
    void setUp() {
        service = new JudgeSubmitService(taskMapper, questionClient, kafkaTemplate,
                new ObjectMapper(), new InternalTokenProperties());
    }

    @Test
    void queryReturnsFailedCaseDetails() {
        JudgeTask task = finishedTask("""
                {"caseIndex":2,"isSample":true,"input":"[1,2]","expected":"3","actual":"4"}
                """);
        when(taskMapper.selectOne(any())).thenReturn(task);

        JudgeResultVO result = service.getByNo(7L, "S-10");

        assertEquals("WA", result.getResult());
        assertEquals(2, result.getFailedCase().get("caseIndex"));
        assertEquals(true, result.getFailedCase().get("isSample"));
        assertEquals("4", result.getFailedCase().get("actual"));
    }

    @Test
    void malformedFailedCaseDoesNotBreakQuery() {
        JudgeTask task = finishedTask("{not-json");
        when(taskMapper.selectOne(any())).thenReturn(task);

        JudgeResultVO result = service.getByNo(7L, "S-10");

        assertEquals("S-10", result.getSubmissionNo());
        assertNull(result.getFailedCase());
    }

    private JudgeTask finishedTask(String failedCase) {
        JudgeTask task = new JudgeTask();
        task.setSubmissionNo("S-10");
        task.setUserId(7L);
        task.setStatus(JudgeTask.STATUS_FINISHED);
        task.setResult("WA");
        task.setFailedCase(failedCase);
        return task;
    }
}
