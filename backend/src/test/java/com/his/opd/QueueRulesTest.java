package com.his.opd;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QueueRulesTest {

    @Test
    void onTimeFollowsQueueNumber() {
        assertTrue(QueueRules.onTimeKey(3) < QueueRules.onTimeKey(4));
    }

    @Test
    void rejoinAfterNWaitingPatients() {
        List<Long> keys = List.of(1000L, 2000L, 5000L, 6000L, 9000L);
        long k = QueueRules.rejoinKey(keys, 3, 2);
        assertTrue(k > 5000 && k < 6000, "排在第 3 位之后、第 4 位之前: " + k);
        // 候诊人数不足 N：排到最后
        assertTrue(QueueRules.rejoinKey(List.of(1000L, 2000L), 3, 1) > 2000);
        // 没有人候诊：按自己的序号
        assertEquals(QueueRules.onTimeKey(7), QueueRules.rejoinKey(List.of(), 3, 7));
        // 没有空位：与前一位同值（再按签到时间）
        assertEquals(1000L, QueueRules.rejoinKey(List.of(1000L, 1001L), 1, 9));
    }

    @Test
    void priorityGoesFirst() {
        assertTrue(QueueRules.priorityKey(List.of(3000L, 4000L), 9) < 3000);
        assertEquals(QueueRules.onTimeKey(9), QueueRules.priorityKey(List.of(), 9));
    }

    @Test
    void masksNames() {
        assertEquals("张*", QueueRules.maskName("张三"));
        assertEquals("张*丰", QueueRules.maskName("张三丰"));
        assertEquals("欧**娜", QueueRules.maskName("欧阳娜娜"));
        assertEquals("王", QueueRules.maskName("王"));
        assertEquals("W*** F***", QueueRules.maskName("Wang Fang"));
        assertEquals("*", QueueRules.maskName(" "));
    }
}
