package com.his.pharmacy;

import com.his.clinical.RxPharmacyHook;
import com.his.common.exception.BizException;
import com.his.org.Dept;
import com.his.pharmacy.PharmacyEntities.RxTask;
import com.his.pharmacy.PharmacyEntities.RxTaskItem;
import com.his.pharmacy.PharmacyEntities.Stock;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** 医生站签发 / 作废处方时的药房处理：校验库存并预占、释放预占、提供审方与发药状态。 */
@Component
public class PharmacyRxHook implements RxPharmacyHook {
    private final PharmacyTasks t;
    private final PharmacyMappers.StockMapper stocks;
    private final StockService stock;
    private final PharmacyAccess access;

    public PharmacyRxHook(PharmacyTasks t, PharmacyMappers.StockMapper stocks, StockService stock, PharmacyAccess access) {
        this.t = t; this.stocks = stocks; this.stock = stock; this.access = access;
    }

    @Override
    public void submitted(RxInfo rx) {
        Dept ph = access.requireForKind(rx.rxKind());
        Map<String, BigDecimal> need = new TreeMap<>();
        Map<String, RxItemInfo> first = new HashMap<>();
        for (RxItemInfo i : rx.items()) {
            need.merge(i.drugCode(), i.qty(), BigDecimal::add);
            first.putIfAbsent(i.drugCode(), i);
        }
        // 按编码顺序锁库存行，再算可用（签发与发药、入库互斥）
        Map<String, Stock> locked = stocks.lock(ph.getId(), need.keySet()).stream().collect(Collectors.toMap(Stock::getDrugCode, s -> s));
        Map<String, BigDecimal> res = stock.reserved(ph.getId(), need.keySet());
        for (var e : need.entrySet()) {
            Stock s = locked.get(e.getKey());
            BigDecimal avail = (s == null ? BigDecimal.ZERO : s.getQty()).subtract(res.getOrDefault(e.getKey(), BigDecimal.ZERO));
            if (avail.compareTo(e.getValue()) < 0) {
                RxItemInfo i = first.get(e.getKey());
                throw new BizException("pharmacy.stockShort", i.drugName(), StockService.fmt(avail.max(BigDecimal.ZERO)),
                        StockService.fmt(e.getValue()), i.unit() == null ? "" : i.unit());
            }
        }
        RxTask task = new RxTask();
        task.setRxId(rx.rxId());
        task.setRxNo(rx.rxNo());
        task.setRxKind(rx.rxKind());
        task.setPharmacyId(ph.getId());
        task.setPatientId(rx.patientId());
        task.setVisitId(rx.visitId());
        task.setDeptId(rx.deptId());
        task.setDoctorId(rx.doctorId());
        task.setDoctorName(rx.doctorName());
        task.setRxDate(LocalDate.now());
        task.setReviewStatus(RxTask.PENDING);
        task.setStatus(RxTask.ACTIVE);
        t.tasks.insert(task);
        for (RxItemInfo i : rx.items()) {
            RxTaskItem it = new RxTaskItem();
            it.setTaskId(task.getId());
            it.setPharmacyId(ph.getId());
            it.setRxItemId(i.itemId());
            it.setDrugCode(i.drugCode());
            it.setDrugName(i.drugName());
            it.setSpec(i.spec());
            it.setUnit(i.unit());
            it.setQty(i.qty());
            it.setStatus(RxTaskItem.RESERVED);
            t.items.insert(it);
        }
    }

    @Override
    public void cancelled(Long rxId) {
        RxTask task = t.byRx(rxId);
        if (task == null || RxTask.CLOSED.equals(task.getStatus())) return;
        List<RxTaskItem> list = t.itemsOf(task.getId());
        if (list.stream().anyMatch(i -> RxTaskItem.DISPENSED.equals(i.getStatus()))) throw new BizException("pharmacy.dispensedCannotCancel");
        t.release(list);
        task = t.tasks.selectById(task.getId());
        task.setStatus(RxTask.CLOSED);
        task.setCloseReason(RxTask.CLOSE_CANCELLED);
        if (t.tasks.updateById(task) != 1) throw new BizException("error.concurrentUpdate");
    }

    @Override
    public Map<Long, PharmStatus> status(Collection<Long> rxIds) {
        if (rxIds.isEmpty()) return Map.of();
        Map<Long, PharmStatus> m = new HashMap<>();
        t.tasks.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<RxTask>().in(RxTask::getRxId, rxIds))
                .forEach(x -> m.put(x.getRxId(), new PharmStatus(x.getReviewStatus(), x.getReviewComment(), x.getReviewerName(),
                        x.getStatus(), x.getCloseReason(), x.getDispensedName(), x.getDispensedAt())));
        return m;
    }

    @Override
    public Availability available(String rxKind, Collection<String> drugCodes) {
        Dept ph = access.forKind(rxKind);
        if (ph == null) return null;
        List<String> codes = drugCodes.stream().filter(Objects::nonNull).distinct().toList();
        return new Availability(ph.getId(), ph.getName(), ph.getNameEn(), stock.available(ph.getId(), codes));
    }
}
