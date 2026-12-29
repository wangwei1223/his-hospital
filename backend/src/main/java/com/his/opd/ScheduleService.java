package com.his.opd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.catalog.PriceService;
import com.his.common.exception.BizException;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

/** 出诊排班与号源（OPD-01）：周模板、按模板生成排班、临时加排、停诊。 */
@Service
public class ScheduleService {
    public static final Set<String> PERIODS = Set.of("AM", "PM", "EVE");
    public static final Set<String> CLINIC_TYPES = Set.of("GENERAL", "ASSOCIATE", "CHIEF", "EXPERT", "EMERGENCY");
    private static final int MAX_GENERATE_DAYS = 31;

    private final OpdMappers.TemplateMapper templates;
    private final OpdMappers.ScheduleMapper schedules;
    private final OpdMappers.SlotMapper slots;
    private final OpdMappers.VisitMapper visits;
    private final DeptService depts;
    private final StaffService staff;
    private final PriceService prices;
    private final ParamService params;

    public ScheduleService(OpdMappers.TemplateMapper templates, OpdMappers.ScheduleMapper schedules, OpdMappers.SlotMapper slots,
                           OpdMappers.VisitMapper visits, DeptService depts, StaffService staff, PriceService prices, ParamService params) {
        this.templates = templates; this.schedules = schedules; this.slots = slots; this.visits = visits;
        this.depts = depts; this.staff = staff; this.prices = prices; this.params = params;
    }

    // ------------------------------------------------------------------ 数据结构

    /** 排班表单（模板与单次排班共用）。clinicType、chargeItemCode 为空时按医生职称取默认值。 */
    public record ScheduleForm(Long deptId, Long doctorId, Integer weekday, LocalDate workDate, String period, LocalTime startTime,
                               LocalTime endTime, Integer slotMinutes, Integer slotCapacity, String clinicType, String chargeItemCode,
                               String remark, Long roomId) {}

    public record TemplateVO(Long id, Long deptId, Long doctorId, String doctorName, String doctorNameEn, String titleCode,
                             Integer weekday, String period, LocalTime startTime, LocalTime endTime, Integer slotMinutes,
                             Integer slotCapacity, String clinicType, String chargeItemCode, Integer status, String remark, Long roomId) {}

    public record SlotVO(Long id, Integer seqNo, LocalTime startTime, LocalTime endTime, Integer capacity, Integer used, Integer noStart) {}

    public record ScheduleVO(Long id, Long deptId, Long doctorId, String doctorName, String doctorNameEn, String titleCode,
                             LocalDate workDate, String period, LocalTime startTime, LocalTime endTime, Integer slotMinutes,
                             Integer slotCapacity, String clinicType, String chargeItemCode, String chargeItemName, BigDecimal fee,
                             String status, String stopReason, int capacity, int used, List<SlotVO> slots, Long roomId) {}

    public record Defaults(String clinicType, String chargeItemCode) {}

    public record GenerateResult(int created, int skipped) {}

    /** 拆分出的时段。 */
    public record SlotPlan(int seqNo, LocalTime start, LocalTime end, int capacity, int noStart) {}

    // ------------------------------------------------------------------ 纯计算（单元测试覆盖）

    /** 按时段长度把出诊时间切成号源时段；最后一段不足时长也算一段。序号按时段连续编排。 */
    public static List<SlotPlan> split(LocalTime start, LocalTime end, int minutes, int capacity) {
        if (start == null || end == null || !end.isAfter(start) || minutes < 5 || minutes > 240 || capacity < 1 || capacity > 200)
            throw new BizException("opd.badSlotPlan");
        List<SlotPlan> out = new ArrayList<>();
        LocalTime t = start;
        int seq = 1;
        while (t.isBefore(end)) {
            LocalTime next = t.plusMinutes(minutes);
            // plusMinutes 跨过午夜会回绕
            if (!next.isAfter(t) || next.isAfter(end)) next = end;
            out.add(new SlotPlan(seq, t, next, capacity, (seq - 1) * capacity + 1));
            seq++;
            t = next;
            if (out.size() > 100) throw new BizException("opd.badSlotPlan");
        }
        return out;
    }

    /** 取号：从本时段起始序号开始，取第一个未被占用的序号。 */
    public static int pickQueueNo(int noStart, Collection<Integer> taken) {
        Set<Integer> set = new HashSet<>(taken);
        int n = Math.max(1, noStart);
        while (set.contains(n)) n++;
        return n;
    }

    /** 默认号别：急诊科为急诊号；主任医师主任号、副主任医师副主任号，其余普通号。 */
    public static String defaultClinicType(boolean emergencyDept, String titleCode) {
        if (emergencyDept) return "EMERGENCY";
        if ("231".equals(titleCode)) return "CHIEF";
        if ("232".equals(titleCode)) return "ASSOCIATE";
        return "GENERAL";
    }

    // ------------------------------------------------------------------ 默认值与校验

    public Defaults defaults(Long deptId, Long doctorId) {
        Dept d = depts.get(deptId);
        String title = doctorId == null ? null : staff.get(doctorId).getTitleCode();
        boolean emergency = Arrays.stream(params.get("opd.emergencyDeptCodes", "").split(","))
                .map(String::trim).anyMatch(c -> !c.isEmpty() && c.equals(d.getCode()));
        String type = defaultClinicType(emergency, title);
        return new Defaults(type, params.get("opd.consultItem." + type, null));
    }

    /** 校验并补齐表单，返回 [号别, 诊查费项目]。 */
    private Defaults normalize(ScheduleForm f) {
        if (f.deptId() == null) throw new BizException("error.validation", "deptId");
        Dept d = depts.get(f.deptId());
        if (!Integer.valueOf(1).equals(d.getOutpatient()) || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("opd.deptNotOutpatient", d.getName());
        if (f.doctorId() != null) {
            Staff s = staff.get(f.doctorId());
            if (!"DOCTOR".equals(s.getStaffType()) || !Integer.valueOf(1).equals(s.getStatus())) throw new BizException("opd.notDoctor", s.getName());
        }
        if (f.period() == null || !PERIODS.contains(f.period())) throw new BizException("error.validation", "period");
        split(f.startTime(), f.endTime(), f.slotMinutes() == null ? 0 : f.slotMinutes(), f.slotCapacity() == null ? 0 : f.slotCapacity());
        Defaults def = defaults(f.deptId(), f.doctorId());
        String type = blank(f.clinicType()) ? def.clinicType() : f.clinicType();
        if (!CLINIC_TYPES.contains(type)) throw new BizException("error.validation", "clinicType");
        String item = blank(f.chargeItemCode()) ? params.get("opd.consultItem." + type, def.chargeItemCode()) : f.chargeItemCode().trim();
        if (blank(item)) throw new BizException("error.validation", "chargeItemCode");
        prices.item("CHARGE", item);       // 不存在则报错
        return new Defaults(type, item);
    }

    // ------------------------------------------------------------------ 模板

    public List<TemplateVO> templates(Long deptId) {
        List<ScheduleTemplate> list = templates.selectList(new LambdaQueryWrapper<ScheduleTemplate>()
                .eq(deptId != null, ScheduleTemplate::getDeptId, deptId)
                .orderByAsc(ScheduleTemplate::getDeptId).orderByAsc(ScheduleTemplate::getWeekday).orderByAsc(ScheduleTemplate::getStartTime));
        Map<Long, Staff> docs = doctors(list.stream().map(ScheduleTemplate::getDoctorId).toList());
        return list.stream().map(t -> {
            Staff s = docs.get(t.getDoctorId());
            return new TemplateVO(t.getId(), t.getDeptId(), t.getDoctorId(), s == null ? null : s.getName(), s == null ? null : s.getNameEn(),
                    s == null ? null : s.getTitleCode(), t.getWeekday(), t.getPeriod(), t.getStartTime(), t.getEndTime(), t.getSlotMinutes(),
                    t.getSlotCapacity(), t.getClinicType(), t.getChargeItemCode(), t.getStatus(), t.getRemark(), t.getRoomId());
        }).toList();
    }

    @Transactional
    public ScheduleTemplate saveTemplate(Long id, ScheduleForm f) {
        if (f.weekday() == null || f.weekday() < 1 || f.weekday() > 7) throw new BizException("error.validation", "weekday");
        Defaults d = normalize(f);
        ScheduleTemplate t = id == null ? new ScheduleTemplate() : template(id);
        boolean dup = templates.exists(new LambdaQueryWrapper<ScheduleTemplate>().eq(ScheduleTemplate::getDeptId, f.deptId())
                .and(w -> { if (f.doctorId() == null) w.isNull(ScheduleTemplate::getDoctorId); else w.eq(ScheduleTemplate::getDoctorId, f.doctorId()); })
                .eq(ScheduleTemplate::getWeekday, f.weekday()).eq(ScheduleTemplate::getPeriod, f.period())
                .ne(id != null, ScheduleTemplate::getId, id));
        if (dup) throw new BizException("opd.templateExists");
        t.setDeptId(f.deptId());
        t.setDoctorId(f.doctorId());
        t.setWeekday(f.weekday());
        t.setPeriod(f.period());
        t.setStartTime(f.startTime());
        t.setEndTime(f.endTime());
        t.setSlotMinutes(f.slotMinutes());
        t.setSlotCapacity(f.slotCapacity());
        t.setClinicType(d.clinicType());
        t.setChargeItemCode(d.chargeItemCode());
        t.setRemark(f.remark());
        t.setRoomId(f.roomId());
        if (id == null) { t.setStatus(1); templates.insert(t); } else templates.updateById(t);
        return t;
    }

    @Transactional
    public void setTemplateStatus(Long id, int status) {
        ScheduleTemplate t = template(id);
        t.setStatus(status == 1 ? 1 : 0);
        templates.updateById(t);
    }

    @Transactional
    public void deleteTemplate(Long id) {
        templates.deleteById(template(id).getId());
    }

    private ScheduleTemplate template(Long id) {
        ScheduleTemplate t = templates.selectById(id);
        if (t == null) throw BizException.notFound("template");
        return t;
    }

    /** 按启用的模板生成日期范围内的排班；已有排班（含停诊）的跳过。 */
    @Transactional
    public GenerateResult generate(LocalDate from, LocalDate to, Long deptId) {
        if (from == null || to == null || to.isBefore(from) || from.plusDays(MAX_GENERATE_DAYS).isBefore(to))
            throw new BizException("opd.badDateRange", MAX_GENERATE_DAYS);
        if (from.isBefore(LocalDate.now())) throw new BizException("opd.pastDate");
        List<ScheduleTemplate> list = templates.selectList(new LambdaQueryWrapper<ScheduleTemplate>()
                .eq(ScheduleTemplate::getStatus, 1).eq(deptId != null, ScheduleTemplate::getDeptId, deptId));
        int created = 0, skipped = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            int wd = d.getDayOfWeek().getValue();
            for (ScheduleTemplate t : list) {
                if (t.getWeekday() != wd) continue;
                if (find(t.getDeptId(), t.getDoctorId(), d, t.getPeriod()) != null) { skipped++; continue; }
                Schedule s = new Schedule();
                s.setDeptId(t.getDeptId());
                s.setDoctorId(t.getDoctorId());
                s.setWorkDate(d);
                s.setPeriod(t.getPeriod());
                s.setStartTime(t.getStartTime());
                s.setEndTime(t.getEndTime());
                s.setSlotMinutes(t.getSlotMinutes());
                s.setSlotCapacity(t.getSlotCapacity());
                s.setClinicType(t.getClinicType());
                s.setChargeItemCode(t.getChargeItemCode());
                s.setTemplateId(t.getId());
                s.setRoomId(t.getRoomId());
                insertWithSlots(s);
                created++;
            }
        }
        return new GenerateResult(created, skipped);
    }

    /** 给某医生（或科室普通号）还没有诊室的模板和今后的排班指定诊室，返回更新条数。 */
    @Transactional
    public int fillRoom(Long deptId, Long doctorId, Long roomId) {
        int n = 0;
        for (ScheduleTemplate t : templates.selectList(new LambdaQueryWrapper<ScheduleTemplate>().eq(ScheduleTemplate::getDeptId, deptId)
                .eq(doctorId != null, ScheduleTemplate::getDoctorId, doctorId).isNull(doctorId == null, ScheduleTemplate::getDoctorId)
                .isNull(ScheduleTemplate::getRoomId))) {
            t.setRoomId(roomId); templates.updateById(t); n++;
        }
        for (Schedule s : schedules.selectList(new LambdaQueryWrapper<Schedule>().eq(Schedule::getDeptId, deptId)
                .eq(doctorId != null, Schedule::getDoctorId, doctorId).isNull(doctorId == null, Schedule::getDoctorId)
                .isNull(Schedule::getRoomId).ge(Schedule::getWorkDate, LocalDate.now()))) {
            s.setRoomId(roomId); schedules.updateById(s); n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ 排班

    public List<ScheduleVO> list(LocalDate from, LocalDate to, Long deptId, Long doctorId) {
        if (from == null || to == null || to.isBefore(from) || from.plusDays(62).isBefore(to)) throw new BizException("error.validation", "date");
        List<Schedule> list = schedules.selectList(new LambdaQueryWrapper<Schedule>()
                .between(Schedule::getWorkDate, from, to).eq(deptId != null, Schedule::getDeptId, deptId)
                .eq(doctorId != null, Schedule::getDoctorId, doctorId)
                .orderByAsc(Schedule::getWorkDate).orderByAsc(Schedule::getStartTime).orderByAsc(Schedule::getDeptId));
        return toVOs(list);
    }

    public ScheduleVO view(Long id) { return toVOs(List.of(get(id))).getFirst(); }

    @Transactional
    public ScheduleVO create(ScheduleForm f) {
        if (f.workDate() == null) throw new BizException("error.validation", "workDate");
        if (f.workDate().isBefore(LocalDate.now())) throw new BizException("opd.pastDate");
        Defaults d = normalize(f);
        if (find(f.deptId(), f.doctorId(), f.workDate(), f.period()) != null) throw new BizException("opd.scheduleExists");
        Schedule s = new Schedule();
        s.setDeptId(f.deptId());
        s.setDoctorId(f.doctorId());
        s.setWorkDate(f.workDate());
        s.setPeriod(f.period());
        s.setStartTime(f.startTime());
        s.setEndTime(f.endTime());
        s.setSlotMinutes(f.slotMinutes());
        s.setSlotCapacity(f.slotCapacity());
        s.setClinicType(d.clinicType());
        s.setChargeItemCode(d.chargeItemCode());
        s.setRoomId(f.roomId());
        insertWithSlots(s);
        return view(s.getId());
    }

    /**
     * 修改排班。号别与诊查费随时可改（已挂号的按原费用，不追溯）；时间与号源结构只能在无人占号时修改；
     * 有占号时只允许增加每段号数。
     */
    @Transactional
    public ScheduleVO update(Long id, ScheduleForm f) {
        Schedule s = get(id);
        if (s.getWorkDate().isBefore(LocalDate.now())) throw new BizException("opd.pastDate");
        ScheduleForm merged = new ScheduleForm(s.getDeptId(), s.getDoctorId(), null, s.getWorkDate(), s.getPeriod(), f.startTime(),
                f.endTime(), f.slotMinutes(), f.slotCapacity(), f.clinicType(), f.chargeItemCode(), f.remark(), f.roomId());
        Defaults d = normalize(merged);
        List<Slot> current = slotsOf(id);
        int used = current.stream().mapToInt(Slot::getUsed).sum();
        boolean structure = !f.startTime().equals(s.getStartTime()) || !f.endTime().equals(s.getEndTime())
                || !f.slotMinutes().equals(s.getSlotMinutes());
        if (structure) {
            if (used > 0) throw new BizException("opd.scheduleInUse");
            current.forEach(x -> slots.deleteById(x.getId()));
            s.setStartTime(f.startTime());
            s.setEndTime(f.endTime());
            s.setSlotMinutes(f.slotMinutes());
            s.setSlotCapacity(f.slotCapacity());
            insertSlots(s);
        } else if (!f.slotCapacity().equals(s.getSlotCapacity())) {
            if (used > 0 && f.slotCapacity() < s.getSlotCapacity()) {
                for (Slot x : current) if (x.getUsed() > f.slotCapacity()) throw new BizException("opd.capacityBelowUsed");
            }
            for (Slot x : current) {
                x.setCapacity(f.slotCapacity());
                slots.updateById(x);
            }
            s.setSlotCapacity(f.slotCapacity());
        }
        s.setClinicType(d.clinicType());
        s.setChargeItemCode(d.chargeItemCode());
        s.setRoomId(f.roomId());
        schedules.updateById(s);
        return view(id);
    }

    /** 停诊：不再接受挂号和预约；已预约、已挂号的患者由调用方列出并通知（退号走退号流程）。 */
    @Transactional
    public ScheduleVO stop(Long id, String reason) {
        if (blank(reason)) throw new BizException("opd.stopReasonRequired");
        Schedule s = get(id);
        s.setStatus(Schedule.STOPPED);
        s.setStopReason(reason.trim().length() > 200 ? reason.trim().substring(0, 200) : reason.trim());
        schedules.updateById(s);
        return view(id);
    }

    @Transactional
    public ScheduleVO resume(Long id) {
        Schedule s = get(id);
        if (s.getWorkDate().isBefore(LocalDate.now())) throw new BizException("opd.pastDate");
        s.setStatus(Schedule.OPEN);
        s.setStopReason(null);
        schedules.updateById(s);
        return view(id);
    }

    /** 删除排班：仅无人占号、也没有就诊记录时允许。 */
    @Transactional
    public void delete(Long id) {
        Schedule s = get(id);
        if (visits.exists(new LambdaQueryWrapper<Visit>().eq(Visit::getScheduleId, id))) throw new BizException("opd.scheduleInUse");
        slotsOf(id).forEach(x -> slots.deleteById(x.getId()));
        schedules.deleteById(s.getId());
    }

    /**
     * 可挂号 / 可预约的排班：出诊中、有号源时段的。当天只列出尚未结束的时段（急诊不受限）。
     */
    public List<ScheduleVO> available(LocalDate date, Long deptId) {
        List<ScheduleVO> list = toVOs(schedules.selectList(new LambdaQueryWrapper<Schedule>()
                .eq(Schedule::getWorkDate, date).eq(Schedule::getStatus, Schedule.OPEN).eq(deptId != null, Schedule::getDeptId, deptId)
                .orderByAsc(Schedule::getDeptId).orderByAsc(Schedule::getStartTime)));
        if (!date.equals(LocalDate.now())) return list;
        LocalTime now = LocalTime.now();
        return list.stream().map(v -> {
            List<SlotVO> open = v.slots().stream().filter(x -> x.endTime().isAfter(now)).toList();
            return new ScheduleVO(v.id(), v.deptId(), v.doctorId(), v.doctorName(), v.doctorNameEn(), v.titleCode(), v.workDate(),
                    v.period(), v.startTime(), v.endTime(), v.slotMinutes(), v.slotCapacity(), v.clinicType(), v.chargeItemCode(),
                    v.chargeItemName(), v.fee(), v.status(), v.stopReason(), v.capacity(), v.used(), open, v.roomId());
        }).filter(v -> !v.slots().isEmpty()).toList();
    }

    // ------------------------------------------------------------------ 号源（供挂号服务调用）

    public Schedule get(Long id) {
        Schedule s = schedules.selectById(id);
        if (s == null) throw BizException.notFound("schedule");
        return s;
    }

    public Slot slot(Long id) {
        Slot s = slots.selectById(id);
        if (s == null) throw BizException.notFound("slot");
        return s;
    }

    public List<Slot> slotsOf(Long scheduleId) {
        return slots.selectList(new LambdaQueryWrapper<Slot>().eq(Slot::getScheduleId, scheduleId).orderByAsc(Slot::getSeqNo));
    }

    /** 占号：无余号时报"已约满"。 */
    public void take(Long slotId) {
        if (slots.take(slotId) != 1) throw new BizException("opd.slotFull");
    }

    public void release(Long slotId) { slots.release(slotId); }

    /** 为挂号成功的就诊分配就诊序号（需在事务内调用）。 */
    public int assignQueueNo(Slot slot) {
        slots.lock(slot.getId());
        return pickQueueNo(slot.getNoStart(), visits.usedQueueNos(slot.getScheduleId()));
    }

    // ------------------------------------------------------------------ 内部

    private Schedule find(Long deptId, Long doctorId, LocalDate date, String period) {
        return schedules.selectOne(new LambdaQueryWrapper<Schedule>().eq(Schedule::getDeptId, deptId)
                .and(w -> { if (doctorId == null) w.isNull(Schedule::getDoctorId); else w.eq(Schedule::getDoctorId, doctorId); })
                .eq(Schedule::getWorkDate, date).eq(Schedule::getPeriod, period).last("LIMIT 1"));
    }

    private void insertWithSlots(Schedule s) {
        s.setId(IdWorker.getId());
        s.setStatus(Schedule.OPEN);
        schedules.insert(s);
        insertSlots(s);
    }

    private void insertSlots(Schedule s) {
        for (SlotPlan p : split(s.getStartTime(), s.getEndTime(), s.getSlotMinutes(), s.getSlotCapacity())) {
            Slot x = new Slot();
            x.setScheduleId(s.getId());
            x.setSeqNo(p.seqNo());
            x.setStartTime(p.start());
            x.setEndTime(p.end());
            x.setCapacity(p.capacity());
            x.setUsed(0);
            x.setNoStart(p.noStart());
            slots.insert(x);
        }
    }

    private Map<Long, Staff> doctors(Collection<Long> ids) {
        Map<Long, Staff> m = new HashMap<>();
        for (Long id : new HashSet<>(ids)) if (id != null) m.put(id, staff.get(id));
        return m;
    }

    private List<ScheduleVO> toVOs(List<Schedule> list) {
        if (list.isEmpty()) return List.of();
        Map<Long, Staff> docs = doctors(list.stream().map(Schedule::getDoctorId).toList());
        Map<Long, List<Slot>> bySchedule = slots.selectList(new LambdaQueryWrapper<Slot>()
                        .in(Slot::getScheduleId, list.stream().map(Schedule::getId).toList()).orderByAsc(Slot::getSeqNo))
                .stream().collect(Collectors.groupingBy(Slot::getScheduleId));
        Set<String> codes = list.stream().map(Schedule::getChargeItemCode).collect(Collectors.toSet());
        Map<String, PriceService.ItemInfo> items = prices.items("CHARGE", codes);
        Map<String, BigDecimal> fees = new HashMap<>();
        prices.pricesAt("CHARGE", codes, LocalDateTime.now()).forEach((k, p) -> fees.put(k, p.getUnitPrice()));
        return list.stream().map(s -> {
            Staff d = docs.get(s.getDoctorId());
            List<SlotVO> sv = bySchedule.getOrDefault(s.getId(), List.of()).stream()
                    .map(x -> new SlotVO(x.getId(), x.getSeqNo(), x.getStartTime(), x.getEndTime(), x.getCapacity(), x.getUsed(), x.getNoStart())).toList();
            PriceService.ItemInfo item = items.get(s.getChargeItemCode());
            return new ScheduleVO(s.getId(), s.getDeptId(), s.getDoctorId(), d == null ? null : d.getName(), d == null ? null : d.getNameEn(),
                    d == null ? null : d.getTitleCode(), s.getWorkDate(), s.getPeriod(), s.getStartTime(), s.getEndTime(), s.getSlotMinutes(),
                    s.getSlotCapacity(), s.getClinicType(), s.getChargeItemCode(), item == null ? null : item.name(),
                    fees.get(s.getChargeItemCode()), s.getStatus(), s.getStopReason(),
                    sv.stream().mapToInt(SlotVO::capacity).sum(), sv.stream().mapToInt(SlotVO::used).sum(), sv, s.getRoomId());
        }).toList();
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
