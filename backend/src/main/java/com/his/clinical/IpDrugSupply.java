package com.his.clinical;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.CatalogServices;
import com.his.catalog.Drug;
import com.his.catalog.Frequency;
import com.his.clinical.IpOrderEntities.IpExec;
import com.his.clinical.IpOrderEntities.IpOrder;
import com.his.clinical.IpOrderEntities.IpOrderHerb;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 住院用药需求（供药房模块领药、发药、退药使用）：每条药品执行记录（每次用药）需要的药品和数量（最小单位，未取整）。
 * 中药一条执行记录（整张中药医嘱）按饮片明细拆成多行。
 */
@Service
public class IpDrugSupply {
    public static final String DAILY = "DAILY", TEMP = "TEMP";

    private final IpOrderEntities.IpExecMapper execs;
    private final IpOrderEntities.IpOrderMapper orders;
    private final IpOrderEntities.IpOrderHerbMapper herbs;
    private final CatalogServices.DrugService drugs;
    private final CatalogServices.FrequencyService frequencies;
    private final InpatientExecService exec;

    public IpDrugSupply(IpOrderEntities.IpExecMapper execs, IpOrderEntities.IpOrderMapper orders, IpOrderEntities.IpOrderHerbMapper herbs,
                        CatalogServices.DrugService drugs, CatalogServices.FrequencyService frequencies, InpatientExecService exec) {
        this.execs = execs; this.orders = orders; this.herbs = herbs; this.drugs = drugs; this.frequencies = frequencies; this.exec = exec;
    }

    /** 一次用药的一种药品。needQty：最小单位用量（未取整）。 */
    public record DrugNeed(Long execId, Long orderId, Long groupId, Long admissionId, Long patientId, Long wardId, Long pharmacyId,
                           String orderNo, String orderType, String category, String frequency, String route, LocalDateTime planAt,
                           String execStatus, String drugCode, String drugName, String spec, String unit, BigDecimal dose, String doseUnit,
                           BigDecimal needQty, Integer herbDoses) {}

    /**
     * 待领药的用药需求。DAILY：长期医嘱（有固定执行时间的）某天的待执行记录（先补生成当天 / 次日的执行记录）；
     * TEMP：临时医嘱和"必要时"医嘱的待执行记录，以及已先执行的"立即"医嘱（之后照常领药）。是否已领由药房模块排除。
     */
    public List<DrugNeed> needs(Long wardId, String kind, LocalDate date) {
        LambdaQueryWrapper<IpExec> w = new LambdaQueryWrapper<IpExec>().eq(IpExec::getWardId, wardId);
        if (DAILY.equals(kind)) {
            exec.prepareDay(wardId, date);
            w.eq(IpExec::getStatus, IpExec.PENDING).ge(IpExec::getPlanAt, date.atStartOfDay()).lt(IpExec::getPlanAt, date.plusDays(1).atStartOfDay());
        } else {
            w.in(IpExec::getStatus, IpExec.PENDING, IpExec.DONE).lt(IpExec::getPlanAt, LocalDate.now().plusDays(2).atStartOfDay())
                    .ge(IpExec::getPlanAt, LocalDate.now().minusDays(7).atStartOfDay());
        }
        List<IpExec> list = execs.selectList(w);
        Map<Long, IpOrder> om = orderMap(list);
        Map<String, Boolean> prn = new HashMap<>();
        List<IpExec> keep = list.stream().filter(e -> {
            IpOrder o = om.get(e.getOrderId());
            if (o == null || !o.drug()) return false;
            boolean isTemp = IpOrder.TEMP.equals(o.getOrderType()) || prn.computeIfAbsent(String.valueOf(o.getFrequency()), this::isPrn);
            if (DAILY.equals(kind)) return !isTemp;
            if (!isTemp) return false;
            return IpExec.PENDING.equals(e.getStatus()) || "ST".equals(o.getFrequency());   // 已执行的只有立即医嘱（先执行后领药）
        }).toList();
        return toNeeds(keep, om);
    }

    /** 指定执行记录当前的用药需求（任何状态），药房发药时重算、退药时判断已不需要的用量。 */
    public List<DrugNeed> byExecIds(Collection<Long> execIds) {
        if (execIds == null || execIds.isEmpty()) return List.of();
        List<IpExec> list = execs.selectByIds(new HashSet<>(execIds));
        return toNeeds(list, orderMap(list));
    }

    private List<DrugNeed> toNeeds(List<IpExec> list, Map<Long, IpOrder> om) {
        if (list.isEmpty()) return List.of();
        Set<Long> herbalIds = om.values().stream().filter(o -> IpOrder.HERBAL.equals(o.getCategory())).map(IpOrder::getId).collect(Collectors.toSet());
        Map<Long, List<IpOrderHerb>> hm = herbalIds.isEmpty() ? Map.of() : herbs.selectList(new LambdaQueryWrapper<IpOrderHerb>()
                .in(IpOrderHerb::getOrderId, herbalIds).orderByAsc(IpOrderHerb::getSortNo)).stream().collect(Collectors.groupingBy(IpOrderHerb::getOrderId));
        Map<String, Drug> dm = drugs.mapByCodes(om.values().stream().filter(o -> IpOrder.DRUG.equals(o.getCategory()) && o.getItemCode() != null)
                .map(IpOrder::getItemCode).distinct().toList());
        List<DrugNeed> out = new ArrayList<>();
        for (IpExec e : list) {
            IpOrder o = om.get(e.getOrderId());
            if (o == null || !o.drug()) continue;
            if (IpOrder.HERBAL.equals(o.getCategory())) {
                for (IpOrderHerb h : hm.getOrDefault(o.getId(), List.of()))
                    out.add(need(e, o, h.getDrugCode(), h.getDrugName(), h.getSpec(), h.getUnit(), h.getDose(), h.getUnit(), h.getQty()));
                continue;
            }
            Drug d = dm.get(o.getItemCode());
            BigDecimal q;
            if (IpOrder.TEMP.equals(o.getOrderType())) q = o.getQty() == null ? BigDecimal.ZERO : o.getQty();   // 临时医嘱：开立的总量
            else q = d != null && d.getDosePerUnit() != null && d.getDosePerUnit().signum() > 0
                    ? o.getDose().divide(d.getDosePerUnit(), 4, RoundingMode.HALF_UP) : o.getDose();          // 长期医嘱：每次剂量换算成最小单位
            out.add(need(e, o, o.getItemCode(), o.getItemName(), o.getSpec(), o.getUnit(), o.getDose(), o.getDoseUnit(), q));
        }
        return out;
    }

    private static DrugNeed need(IpExec e, IpOrder o, String code, String name, String spec, String unit, BigDecimal dose, String doseUnit, BigDecimal q) {
        return new DrugNeed(e.getId(), o.getId(), e.getGroupId(), e.getAdmissionId(), e.getPatientId(), e.getWardId(), o.getExecDeptId(),
                o.getOrderNo(), o.getOrderType(), o.getCategory(), o.getFrequency(), o.getRoute(), e.getPlanAt(), e.getStatus(),
                code, name, spec, unit, dose, doseUnit, q, o.getHerbDoses());
    }

    private boolean isPrn(String code) {
        Frequency f = "null".equals(code) ? null : frequencies.findByCode(code);
        return f == null || f.getExecTimes() == null || f.getExecTimes().isBlank();
    }

    private Map<Long, IpOrder> orderMap(List<IpExec> list) {
        Set<Long> ids = list.stream().map(IpExec::getOrderId).collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : orders.selectByIds(ids).stream().collect(Collectors.toMap(IpOrder::getId, Function.identity()));
    }
}
