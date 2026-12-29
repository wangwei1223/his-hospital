package com.his.init;

import com.his.common.api.PageQuery;
import com.his.opd.ScheduleService;
import com.his.org.StaffService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * 演示环境的门诊排班：为演示医生建周模板（已有模板则不动），并生成今天起 7 天的排班（已有的跳过）。
 * 依赖 DemoDataInitializer 先建好医生档案，所以放在 Java 里而不是 R__ 脚本。
 */
@Slf4j
@Component
@Order(3)
@ConditionalOnProperty(name = "his.demo.enabled", havingValue = "true")
public class DemoScheduleInitializer implements ApplicationRunner {
    private static final LocalTime AM_START = LocalTime.of(8, 0), AM_END = LocalTime.of(12, 0);
    private static final LocalTime PM_START = LocalTime.of(14, 0), PM_END = LocalTime.of(17, 30);
    private static final LocalTime EVE_START = LocalTime.of(18, 0), EVE_END = LocalTime.of(22, 0);

    /** 医生姓名、科室、星期、时段。 */
    private record Plan(String doctor, long deptId, List<Integer> weekdays, List<String> periods, int capacity, long roomId) {}

    private static final List<Plan> PLANS = List.of(
            new Plan("张明", 100, List.of(1, 2, 3, 4, 5), List.of("AM", "PM"), 4, 9101),
            new Plan("高志远", 100, List.of(1, 3, 5), List.of("AM"), 2, 9102),
            new Plan("李强", 101, List.of(1, 2, 3, 4, 5), List.of("AM"), 3, 9103),
            new Plan("林慧", 102, List.of(2, 4), List.of("AM", "PM"), 3, 9104),
            new Plan("王芳", 103, List.of(1, 2, 3, 4, 5, 6), List.of("AM", "PM"), 4, 9105),
            new Plan("杨振华", 104, List.of(1, 2, 3, 4, 5), List.of("AM"), 3, 9106),
            new Plan("徐斌", 105, List.of(1, 2, 3, 4, 5, 6, 7), List.of("AM", "PM", "EVE"), 4, 9107),
            new Plan("朱丽娜", 106, List.of(1, 2, 3, 4, 5), List.of("AM"), 2, 9108),
            new Plan("胡建国", 107, List.of(1, 3, 5), List.of("AM"), 3, 9109));

    private final ScheduleService schedules;
    private final StaffService staff;

    public DemoScheduleInitializer(ScheduleService schedules, StaffService staff) { this.schedules = schedules; this.staff = staff; }

    private StaffService.StaffVO doctor(Plan p) {
        return staff.page(new PageQuery(), p.doctor(), p.deptId(), "DOCTOR", 1).records().stream()
                .filter(s -> s.name().equals(p.doctor())).findFirst().orElse(null);
    }

    @Override
    public void run(ApplicationArguments args) {
        int templates = 0;
        if (schedules.templates(null).isEmpty()) {
            for (Plan p : PLANS) {
                var doc = doctor(p);
                if (doc == null) { log.warn("演示排班：找不到医生 {}", p.doctor()); continue; }
                for (int wd : p.weekdays()) {
                    for (String period : p.periods()) {
                        LocalTime[] t = switch (period) {
                            case "AM" -> new LocalTime[]{AM_START, AM_END};
                            case "PM" -> new LocalTime[]{PM_START, PM_END};
                            default -> new LocalTime[]{EVE_START, EVE_END};
                        };
                        schedules.saveTemplate(null, new ScheduleService.ScheduleForm(p.deptId(), doc.id(), wd, null, period, t[0], t[1],
                                30, p.capacity(), null, null, null, p.roomId()));
                        templates++;
                    }
                }
            }
        }
        // 补指定诊室（早于 1B-2 建的模板和排班没有诊室）
        int rooms = 0;
        for (Plan p : PLANS) {
            var doc = doctor(p);
            if (doc != null) rooms += schedules.fillRoom(p.deptId(), doc.id(), p.roomId());
        }
        if (rooms > 0) log.info("Demo schedules: rooms assigned to {} templates/schedules.", rooms);
        LocalDate today = LocalDate.now();
        var r = schedules.generate(today, today.plusDays(6), null);
        log.info("Demo schedules: {} templates created, {} schedules generated, {} existing skipped.", templates, r.created(), r.skipped());
    }
}
