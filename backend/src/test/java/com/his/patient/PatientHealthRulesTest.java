package com.his.patient;

import com.his.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class PatientHealthRulesTest {
    @Test
    void occurTimeAcceptsYearMonthOrDate() {
        assertEquals("2015", PatientHealthService.occurTime("2015"));
        assertEquals("2015-06", PatientHealthService.occurTime(" 2015-06 "));
        assertEquals("2015-06-30", PatientHealthService.occurTime("2015-06-30"));
        assertNull(PatientHealthService.occurTime(""));
        assertThrows(BizException.class, () -> PatientHealthService.occurTime("2015-13"));
        assertThrows(BizException.class, () -> PatientHealthService.occurTime("2015-02-30"));
        assertThrows(BizException.class, () -> PatientHealthService.occurTime("15年"));
        assertThrows(BizException.class, () -> PatientHealthService.occurTime(String.valueOf(LocalDate.now().getYear() + 1)));
        assertThrows(BizException.class, () -> PatientHealthService.occurTime("1850"));
    }
}
