package com.his.hr;

import com.his.common.i18n.Messages;
import com.his.common.report.Xlsx;
import com.his.dict.DictItem;
import com.his.dict.DictService;
import com.his.hr.HrProfileService.Row;
import com.his.hr.RosterService.Member;
import com.his.hr.RosterService.ShiftVO;
import com.his.hr.RosterService.Week;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;

/** 人事排班导出 Excel：人员档案（含到期预警）、科室周排班表。 */
@Component
public class HrExport {
    private final Messages messages;
    private final DictService dict;

    public HrExport(Messages messages, DictService dict) { this.messages = messages; this.dict = dict; }

    private String t(String key, Object... args) { return messages.get(key, args); }

    private Map<String, String> dictNames(String type) {
        Map<String, String> m = new HashMap<>();
        for (DictItem i : dict.items(type, false)) m.put(i.getItemCode(), RosterService.pick(i.getName(), i.getNameEn()));
        return m;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private String status(String s, Long days) {
        if (s == null || "NONE".equals(s)) return "";
        String label = t("hr.status." + s);
        return days == null ? label : label + "（" + days + "）";
    }

    public byte[] profiles(List<Row> rows, int warnDays) {
        Map<String, String> title = dictNames("TITLE"), edu = dictNames("HR_EDUCATION"), deg = dictNames("HR_DEGREE"), emp = dictNames("HR_EMPLOY_TYPE"),
                lvl = dictNames("HR_NURSE_LEVEL");
        List<String> heads = List.of(t("hr.f.code"), t("hr.f.name"), t("hr.f.dept"), t("hr.f.staffType"), t("hr.f.title"), t("hr.f.nurseLevel"),
                t("hr.f.education"), t("hr.f.degree"), t("hr.f.employType"), t("hr.f.entryDate"), t("hr.f.contractEnd"), t("hr.f.contractStatus"),
                t("hr.f.licenseExpiry"), t("hr.f.licenseStatus"), t("hr.f.certs"), t("hr.f.certWarn"));
        List<Integer> widths = List.of(10, 10, 16, 10, 12, 8, 10, 8, 10, 12, 12, 14, 12, 14, 8, 8);
        List<List<Object>> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Arrays.asList(r.code(), RosterService.pick(r.name(), r.nameEn()), nz(RosterService.pick(r.deptName(), r.deptNameEn())),
                    r.staffType() == null ? "" : t("hr.staffType." + r.staffType()), nz(title.get(r.titleCode())), nz(lvl.get(r.nurseLevel())),
                    nz(edu.get(r.education())), nz(deg.get(r.degree())), nz(emp.get(r.employType())), date(r.entryDate()), date(r.contractEnd()),
                    status(r.contractStatus(), r.contractDaysLeft()), date(r.licenseExpiry()), status(r.licenseStatus(), r.licenseDaysLeft()),
                    r.certCount(), r.certWarnCount()));
        }
        return new Xlsx().add(Xlsx.table(t("hr.x.profileSheet"), t("hr.x.profileTitle", warnDays), heads, widths, out, null)).bytes();
    }

    private static String date(LocalDate d) { return d == null ? "" : d.toString(); }

    public byte[] week(Week w) {
        Map<Long, ShiftVO> sm = new HashMap<>();
        w.shifts().forEach(s -> sm.put(s.id(), s));
        boolean en = "en".equals(org.springframework.context.i18n.LocaleContextHolder.getLocale().getLanguage());
        List<String> heads = new ArrayList<>(List.of(t("hr.f.name"), t("hr.f.nurseLevel")));
        for (LocalDate d : w.days()) heads.add(d.toString().substring(5) + " " + t("hr.dow." + d.getDayOfWeek().getValue()));
        heads.add(t("hr.f.hours"));
        heads.add(t("hr.f.warns"));
        List<Integer> widths = new ArrayList<>(List.of(12, 8));
        w.days().forEach(d -> widths.add(12));
        widths.add(8);
        widths.add(30);
        Map<String, String> lvl = dictNames("HR_NURSE_LEVEL");
        List<List<Object>> rows = new ArrayList<>();
        for (Member m : w.members()) {
            List<Object> row = new ArrayList<>(List.of(RosterService.pick(m.name(), m.nameEn()), nz(lvl.get(m.nurseLevel()))));
            for (LocalDate d : w.days()) {
                List<String> parts = new ArrayList<>();
                for (Long id : m.cells().getOrDefault(d.toString(), List.of())) {
                    ShiftVO s = sm.get(id);
                    if (s != null) parts.add(en && s.abbrEn() != null ? s.abbrEn() : s.abbr());
                }
                m.elsewhere().stream().filter(e -> e.date().equals(d)).forEach(e -> {
                    ShiftVO s = sm.get(e.shiftId());
                    if (s != null) parts.add((en && s.abbrEn() != null ? s.abbrEn() : s.abbr()) + "@" + nz(RosterService.pick(e.deptName(), e.deptNameEn())));
                });
                row.add(String.join(" ", parts));
            }
            row.add(m.hours());
            List<String> ws = new ArrayList<>();
            m.warns().forEach(x -> ws.add(t("hr.warn." + x.code(), x.date() == null ? "" : x.date().toString().substring(5), x.arg())));
            row.add(String.join("；", ws));
            rows.add(row);
        }
        // 每日各班次人数
        for (ShiftVO s : w.shifts()) {
            if (!"WORK".equals(s.kind()) || s.status() == null || s.status() != 1) continue;
            List<Object> row = new ArrayList<>(List.of(RosterService.pick(s.name(), s.nameEn()), t("hr.f.min", s.minStaff())));
            for (LocalDate d : w.days()) {
                long n = w.members().stream().filter(m -> m.cells().getOrDefault(d.toString(), List.of()).contains(s.id())).count();
                row.add(n);
            }
            row.add("");
            row.add("");
            rows.add(row);
        }
        String title = t("hr.x.weekTitle", RosterService.pick(w.deptName(), w.deptNameEn()), w.weekStart(), w.weekStart().plusDays(6),
                t("hr.weekStatus." + w.status()));
        return new Xlsx().add(Xlsx.table(t("hr.x.weekSheet"), title, heads, widths, rows, null)).bytes();
    }
}
