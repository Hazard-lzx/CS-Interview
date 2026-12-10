package com.csinterview.plan.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.csinterview.common.pojo.plan.entity.BehaviorEvent;
import com.csinterview.common.pojo.plan.event.BehaviorEventMessage;
import com.csinterview.plan.mapper.BehaviorEventMapper;
import com.csinterview.question.mapper.MasterySnapshotMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MasteryServiceIdempotencyTest {

    @Mock
    private BehaviorEventMapper behaviorEventMapper;

    @Mock
    private MasterySnapshotMapper masterySnapshotMapper;

    @InjectMocks
    private MasteryService masteryService;

    @Test
    @SuppressWarnings("unchecked")
    void duplicateEventKeyDoesNotUpdateMasteryTwice() {
        BehaviorEventMessage event = BehaviorEventMessage.judge(7L, 11L, 20L, true);
        event.setEventKey("judge:10:11");
        when(behaviorEventMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        masteryService.apply(event);

        verify(behaviorEventMapper, never()).insert(any(BehaviorEvent.class));
        verifyNoInteractions(masterySnapshotMapper);
    }
}
