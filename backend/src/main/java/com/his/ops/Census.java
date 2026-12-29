package com.his.ops;

import com.his.ipd.IpdStatsService.StayRow;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.BiConsumer;

/** 床日：每天 24 时（当天未过完按当前时刻）在床的住院记录。经营报表、绩效共用。 */
final class Census {
    private Census() {}

    /** 对 [from, lastDay] 中每一天、该天 24 时在床的每条床位记录调用 f。 */
    static void forEach(List<StayRow> stays, LocalDate from, LocalDate lastDay, LocalDateTime now, BiConsumer<LocalDate, StayRow> f) {
        for (StayRow s : stays) {
            LocalDate a = s.startAt().toLocalDate().isBefore(from) ? from : s.startAt().toLocalDate();
            for (LocalDate day = a; !day.isAfter(lastDay); day = day.plusDays(1)) {
                LocalDateTime mid = day.plusDays(1).atStartOfDay();
                if (mid.isAfter(now)) mid = now;
                if (!s.startAt().isBefore(mid)) continue;
                if (s.endAt() != null && !s.endAt().isAfter(mid)) break;
                f.accept(day, s);
            }
        }
    }
}
