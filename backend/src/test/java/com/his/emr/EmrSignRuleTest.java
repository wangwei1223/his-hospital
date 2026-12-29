package com.his.emr;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 审签职称等级（GB/T 8561）：主任 231 > 副主任 232 > 主治 233 > 住院 234；未知职称最低。 */
class EmrSignRuleTest {
    @Test
    void titleRank() {
        assertThat(EmrService.rank("231")).isGreaterThan(EmrService.rank("232"));
        assertThat(EmrService.rank("232")).isGreaterThan(EmrService.rank("233"));
        assertThat(EmrService.rank("233")).isGreaterThan(EmrService.rank("234"));
        assertThat(EmrService.rank("234")).isGreaterThan(EmrService.rank(null));
        assertThat(EmrService.rank("999")).isZero();
    }
}
