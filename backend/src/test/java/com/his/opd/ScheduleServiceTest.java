package com.his.opd;

import com.his.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScheduleServiceTest {

    @Test
    void splitsSessionIntoSlotsWithContinuousQueueNumbers() {
        var slots = ScheduleService.split(LocalTime.of(8, 0), LocalTime.of(12, 0), 30, 4);
        assertEquals(8, slots.size());
        assertEquals(LocalTime.of(8, 0), slots.getFirst().start());
        assertEquals(LocalTime.of(8, 30), slots.getFirst().end());
        assertEquals(1, slots.getFirst().noStart());
        assertEquals(5, slots.get(1).noStart());
        assertEquals(29, slots.getLast().noStart());
        assertEquals(LocalTime.of(12, 0), slots.getLast().end());
    }

    @Test
    void lastShortSlotIsKept() {
        var slots = ScheduleService.split(LocalTime.of(14, 0), LocalTime.of(17, 30), 60, 3);
        assertEquals(4, slots.size());
        assertEquals(LocalTime.of(17, 0), slots.getLast().start());
        assertEquals(LocalTime.of(17, 30), slots.getLast().end());
    }

    @Test
    void eveningSessionEndingAtMidnightDoesNotLoop() {
        var slots = ScheduleService.split(LocalTime.of(22, 0), LocalTime.of(23, 59), 60, 2);
        assertEquals(2, slots.size());
        assertEquals(LocalTime.of(23, 59), slots.getLast().end());
    }

    @Test
    void rejectsBadPlans() {
        assertThrows(BizException.class, () -> ScheduleService.split(LocalTime.of(12, 0), LocalTime.of(8, 0), 30, 4));
        assertThrows(BizException.class, () -> ScheduleService.split(LocalTime.of(8, 0), LocalTime.of(12, 0), 0, 4));
        assertThrows(BizException.class, () -> ScheduleService.split(LocalTime.of(8, 0), LocalTime.of(12, 0), 30, 0));
        assertThrows(BizException.class, () -> ScheduleService.split(null, LocalTime.of(12, 0), 30, 4));
    }

    @Test
    void picksLowestFreeQueueNumberFromSlotStart() {
        assertEquals(5, ScheduleService.pickQueueNo(5, List.of()));
        assertEquals(7, ScheduleService.pickQueueNo(5, List.of(1, 5, 6)));
        // 退号释放的序号可以再用
        assertEquals(2, ScheduleService.pickQueueNo(1, List.of(1, 3)));
    }

    @Test
    void defaultClinicTypeFollowsDeptAndTitle() {
        assertEquals("EMERGENCY", ScheduleService.defaultClinicType(true, "231"));
        assertEquals("CHIEF", ScheduleService.defaultClinicType(false, "231"));
        assertEquals("ASSOCIATE", ScheduleService.defaultClinicType(false, "232"));
        assertEquals("GENERAL", ScheduleService.defaultClinicType(false, "233"));
        assertEquals("GENERAL", ScheduleService.defaultClinicType(false, null));
    }
}
