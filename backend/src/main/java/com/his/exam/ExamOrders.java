package com.his.exam;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.clinical.RequestExamHook;
import com.his.common.exception.BizException;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamOrderItem;
import com.his.exam.ExamEntities.ExamReport;
import com.his.exam.ExamEntities.ExamResult;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 执行单的读取与保存（各服务共用）。 */
@Component
public class ExamOrders {
    final ExamMappers.OrderMapper orders;
    final ExamMappers.OrderItemMapper items;
    final ExamMappers.ReportMapper reports;
    final ExamMappers.ResultMapper results;

    public ExamOrders(ExamMappers.OrderMapper orders, ExamMappers.OrderItemMapper items, ExamMappers.ReportMapper reports,
                      ExamMappers.ResultMapper results) {
        this.orders = orders; this.items = items; this.reports = reports; this.results = results;
    }

    public ExamOrder require(Long id) {
        ExamOrder o = orders.selectById(id);
        if (o == null) throw BizException.notFound("examOrder");
        return o;
    }

    public ExamOrder byRequest(Long requestId) {
        return orders.selectOne(new LambdaQueryWrapper<ExamOrder>().eq(ExamOrder::getRequestId, requestId));
    }

    public List<ExamOrder> byRequests(Collection<Long> requestIds) {
        if (requestIds == null || requestIds.isEmpty()) return List.of();
        return orders.selectList(new LambdaQueryWrapper<ExamOrder>().in(ExamOrder::getRequestId, requestIds));
    }

    public ExamOrder byReqNo(String reqNo) {
        return orders.selectOne(new LambdaQueryWrapper<ExamOrder>().eq(ExamOrder::getReqNo, reqNo));
    }

    public List<ExamOrderItem> itemsOf(Long orderId) {
        return items.selectList(new LambdaQueryWrapper<ExamOrderItem>().eq(ExamOrderItem::getOrderId, orderId).orderByAsc(ExamOrderItem::getCreatedAt)
                .orderByAsc(ExamOrderItem::getId));
    }

    public List<ExamOrderItem> activeItems(Long orderId) {
        return itemsOf(orderId).stream().filter(i -> ExamOrderItem.ACTIVE.equals(i.getStatus())).toList();
    }

    public Map<Long, List<ExamOrderItem>> itemsByOrder(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return Map.of();
        return items.selectList(new LambdaQueryWrapper<ExamOrderItem>().in(ExamOrderItem::getOrderId, orderIds).orderByAsc(ExamOrderItem::getId))
                .stream().collect(Collectors.groupingBy(ExamOrderItem::getOrderId));
    }

    public ExamReport reportOf(Long orderId) {
        return reports.selectOne(new LambdaQueryWrapper<ExamReport>().eq(ExamReport::getOrderId, orderId));
    }

    public Map<Long, ExamReport> reportsByOrder(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return Map.of();
        return reports.selectList(new LambdaQueryWrapper<ExamReport>().in(ExamReport::getOrderId, orderIds)).stream()
                .collect(Collectors.toMap(ExamReport::getOrderId, Function.identity()));
    }

    public List<ExamResult> resultsOf(Long reportId) {
        return results.selectList(new LambdaQueryWrapper<ExamResult>().eq(ExamResult::getReportId, reportId).orderByAsc(ExamResult::getSortNo));
    }

    public void save(ExamOrder o) {
        if (orders.updateById(o) != 1) throw new BizException("error.concurrentUpdate");
    }

    /** 医生站显示用的执行状态。 */
    public RequestExamHook.ExamStatus status(ExamOrder o, ExamReport r) {
        boolean live = r != null && !Integer.valueOf(1).equals(r.getWithdrawn());
        return new RequestExamHook.ExamStatus(o.getId(), o.getStatus(), o.getBarcode(), o.getRejectReason(), o.getRevokeReason(),
                live ? r.getReportedAt() : null, live && Integer.valueOf(1).equals(r.getAbnormal()),
                live && Integer.valueOf(1).equals(r.getCritical()), live && r.getViewedAt() == null);
    }

    static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
