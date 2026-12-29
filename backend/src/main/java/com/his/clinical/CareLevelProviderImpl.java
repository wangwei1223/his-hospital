package com.his.clinical;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.clinical.IpOrderEntities.IpOrder;
import com.his.ipd.CareLevelProvider;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** 护理等级历史：护士校对过的长期护理等级医嘱，开始时间起生效，停止（含预设停止时间）后失效。 */
@Component
public class CareLevelProviderImpl implements CareLevelProvider {
    /** 校对过的状态。STOP_PENDING 在停止被校对前仍然有效。 */
    private static final Set<String> EFFECTIVE = Set.of(IpOrder.VERIFIED, IpOrder.STOP_PENDING, IpOrder.STOPPED, IpOrder.COMPLETED);

    private final IpOrderEntities.IpOrderMapper orders;

    public CareLevelProviderImpl(IpOrderEntities.IpOrderMapper orders) {
        this.orders = orders;
    }

    @Override
    public List<CareLevel> levels(Collection<Long> admissionIds) { return spans(admissionIds, IpOrder.NURSING); }

    @Override
    public List<CareLevel> conditions(Collection<Long> admissionIds) { return spans(admissionIds, IpOrder.CONDITION); }

    private List<CareLevel> spans(Collection<Long> admissionIds, String category) {
        if (admissionIds == null || admissionIds.isEmpty()) return List.of();
        return orders.selectList(new LambdaQueryWrapper<IpOrder>().in(IpOrder::getAdmissionId, admissionIds)
                        .eq(IpOrder::getCategory, category).eq(IpOrder::getOrderType, IpOrder.LONG)
                        .in(IpOrder::getStatus, EFFECTIVE).isNotNull(IpOrder::getVerifiedAt)).stream()
                .filter(o -> o.getStartAt() != null && o.getItemCode() != null)
                .map(o -> new CareLevel(o.getAdmissionId(), o.getItemCode(), o.getStartAt(),
                        IpOrder.STOP_PENDING.equals(o.getStatus()) ? null : o.getStopAt()))
                .filter(l -> l.to() == null || l.to().isAfter(l.from()))
                .sorted(Comparator.comparing(CareLevel::from))
                .toList();
    }
}
