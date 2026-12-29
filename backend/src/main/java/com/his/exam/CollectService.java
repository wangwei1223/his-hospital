package com.his.exam;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.patient.PatientDtos;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 门诊标本采集（OPD-09 条码）：已缴费的检验 / 病理申请 → 打印标本条码（首次打印时分配条码号）→ 确认采集 → 送检（发送 LIS）。
 * LIS 拒收的标本回到待采集，显示拒收原因，用原条码重新采集。
 */
@Service
public class CollectService {
    private final ExamOrders o;
    private final ExamViews views;
    private final PatientService patients;
    private final SeqService seq;

    public CollectService(ExamOrders o, ExamViews views, PatientService patients, SeqService seq) {
        this.o = o; this.views = views; this.patients = patients; this.seq = seq;
    }

    /** 容器：按标本类型给出采集容器，前端翻译显示并打印在条码上。 */
    public static String container(String specimen) {
        if (specimen == null) return "OTHER";
        return switch (specimen) {
            case "BLOOD" -> "EDTA";
            case "SERUM" -> "SST";
            case "PLASMA" -> "CITRATE";
            case "URINE" -> "URINE_CUP";
            case "STOOL" -> "STOOL_BOX";
            case "TISSUE" -> "FORMALIN";
            case "CELL" -> "LBC";
            default -> "OTHER";
        };
    }

    /**
     * 采集队列。status：PENDING 待采集（含被拒收待重采）/ DONE 指定日期已采集。
     * keyword：条码、申请号、门诊号精确匹配，否则按病历号 / 姓名查患者。
     */
    public List<ExamViews.OrderRow> queue(String status, String keyword, LocalDate date) {
        // 门诊采集：住院检验由病区在护士站采集
        LambdaQueryWrapper<ExamOrder> q = new LambdaQueryWrapper<ExamOrder>().eq(ExamOrder::getTarget, ExamOrder.LIS).ne(ExamOrder::getVisitType, "IPD");
        if ("DONE".equals(status)) {
            LocalDate d = date == null ? LocalDate.now() : date;
            q.ge(ExamOrder::getCollectedAt, d.atStartOfDay()).lt(ExamOrder::getCollectedAt, d.plusDays(1).atStartOfDay())
                    .orderByDesc(ExamOrder::getCollectedAt);
        } else {
            q.eq(ExamOrder::getStatus, ExamOrder.WAIT_COLLECT).orderByAsc(ExamOrder::getPaidAt);
        }
        String k = keyword == null ? "" : keyword.trim();
        if (!k.isEmpty()) {
            List<ExamOrder> exact = o.orders.selectList(new LambdaQueryWrapper<ExamOrder>().eq(ExamOrder::getTarget, ExamOrder.LIS)
                    .and(w -> w.eq(ExamOrder::getBarcode, k).or().eq(ExamOrder::getReqNo, k).or().eq(ExamOrder::getVisitNo, k)));
            Set<Long> pids = new HashSet<>();
            exact.forEach(x -> pids.add(x.getPatientId()));
            if (pids.isEmpty()) {
                PageQuery pq = new PageQuery();
                pq.setSize(50);
                patients.search(pq, k).records().forEach(p -> pids.add(p.id()));
            }
            if (pids.isEmpty()) return List.of();
            q.in(ExamOrder::getPatientId, pids);
        }
        q.last("LIMIT 300");
        return views.rows(o.orders.selectList(q));
    }

    public record LabelVO(Long orderId, String barcode, String specimen, String container, String reqNo, String deptName, String deptNameEn,
                          List<ExamViews.ItemVO> items, PatientDtos.PatientVO patient) {}

    /** 打印条码：首次打印分配条码号；已采集的可补打。 */
    @Transactional
    public List<LabelVO> labels(List<Long> ids) {
        List<LabelVO> out = new ArrayList<>();
        for (Long id : distinct(ids)) {
            ExamOrder x = o.require(id);
            if (!ExamOrder.LIS.equals(x.getTarget())) throw new BizException("exam.notSpecimen", x.getReqNo());
            if (!Set.of(ExamOrder.WAIT_COLLECT, ExamOrder.COLLECTED, ExamOrder.RECEIVED, ExamOrder.REPORTED).contains(x.getStatus()))
                throw new BizException("exam.notCollectable", x.getReqNo());
            if (x.getBarcode() == null) {
                x.setBarcode(seq.next("SPECIMEN_BARCODE"));
                o.save(x);
            }
            ExamViews.OrderRow r = views.row(x);
            out.add(new LabelVO(x.getId(), x.getBarcode(), x.getSpecimen(), container(x.getSpecimen()), x.getReqNo(), r.deptName(), r.deptNameEn(),
                    r.items().stream().filter(i -> "ACTIVE".equals(i.status())).toList(), patients.toVO(patients.get(x.getPatientId()))));
        }
        return out;
    }

    /** 确认采集（还没打条码的同时分配条码）。返回需要发送 LIS 的执行单。 */
    @Transactional
    public List<Long> collect(List<Long> ids) {
        SessionUser u = CurrentUser.get();
        List<Long> done = new ArrayList<>();
        for (Long id : distinct(ids)) {
            ExamOrder x = o.require(id);
            if (!ExamOrder.WAIT_COLLECT.equals(x.getStatus())) throw new BizException("exam.notCollectable", x.getReqNo());
            if (o.activeItems(id).isEmpty()) throw new BizException("exam.notCollectable", x.getReqNo());
            if (x.getBarcode() == null) x.setBarcode(seq.next("SPECIMEN_BARCODE"));
            x.setStatus(ExamOrder.COLLECTED);
            x.setCollectedAt(LocalDateTime.now());
            x.setCollectedBy(u.staffId());
            x.setCollectorName(u.displayName());
            x.setSentAt(null);
            x.setSendError(null);
            o.save(x);
            done.add(id);
        }
        return done;
    }

    private static List<Long> distinct(List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new BizException("exam.selectOrders");
        return ids.stream().filter(Objects::nonNull).distinct().toList();
    }
}
