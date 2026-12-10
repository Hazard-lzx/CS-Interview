package com.csinterview.plan.service;

import com.csinterview.common.exception.BizException;
import com.csinterview.common.pojo.plan.entity.StudyPlan;
import com.csinterview.plan.mapper.PlanItemMapper;
import com.csinterview.plan.mapper.StudyPlanMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlanServiceDeleteTest {

    @Mock
    private StudyPlanMapper planMapper;

    @Mock
    private PlanItemMapper itemMapper;

    @Mock
    private ObjectMapper objectMapper;

    @InjectMocks
    private PlanService planService;

    @Test
    void deleteRemovesItemsBeforePlan() {
        StudyPlan plan = new StudyPlan();
        plan.setId(10L);
        plan.setUserId(1L);
        when(planMapper.selectById(10L)).thenReturn(plan);

        planService.delete(1L, 10L);

        InOrder order = inOrder(itemMapper, planMapper);
        order.verify(itemMapper).delete(any());
        order.verify(planMapper).deleteById(10L);
    }

    @Test
    void deleteRejectsOtherUsersPlan() {
        StudyPlan plan = new StudyPlan();
        plan.setId(10L);
        plan.setUserId(2L);
        when(planMapper.selectById(10L)).thenReturn(plan);

        assertThrows(BizException.class, () -> planService.delete(1L, 10L));

        verify(itemMapper, never()).delete(any());
        verify(planMapper, never()).deleteById(anyLong());
    }
}
