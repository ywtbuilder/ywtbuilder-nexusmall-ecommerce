package com.mall.module.order.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mall.module.order.dto.OmsOrderDetail;
import com.mall.module.order.entity.OmsOrder;
import com.mall.module.order.entity.OmsOrderItem;
import com.mall.module.order.entity.OmsOrderOperateHistory;
import com.mall.module.order.entity.OmsOrderSetting;
import com.mall.module.order.mapper.OmsOrderItemMapper;
import com.mall.module.order.mapper.OmsOrderMapper;
import com.mall.module.order.mapper.OmsOrderOperateHistoryMapper;
import com.mall.module.order.mapper.OmsOrderSettingMapper;
import com.mall.module.order.service.CheckoutService;
import com.mall.module.order.service.PortalOrderService;

import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class PortalOrderServiceImpl implements PortalOrderService {

    private final CheckoutService checkout;
    private final OmsOrderMapper orderMapper;
    private final OmsOrderItemMapper orderItemMapper;
    private final OmsOrderOperateHistoryMapper operateHistoryMapper;
    private final OmsOrderSettingMapper orderSettingMapper;

    public PortalOrderServiceImpl(
            OmsOrderMapper orderMapper,
            OmsOrderItemMapper orderItemMapper,
            OmsOrderOperateHistoryMapper operateHistoryMapper,
            OmsOrderSettingMapper orderSettingMapper,
            CheckoutService checkout) {
        this.checkout = checkout;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.operateHistoryMapper = operateHistoryMapper;
        this.orderSettingMapper = orderSettingMapper;
    }

    @Override
    public OmsOrder lockOrder(Long orderId) {
        return orderMapper.selectOne(
                new LambdaQueryWrapper<OmsOrder>().eq(OmsOrder::getId, orderId).last("FOR UPDATE"));
    }

    @Override
    @Transactional
    public int paySuccess(Long orderId, Integer payType) {
        var order = lockOrder(orderId);
        if (order == null || order.getStatus() != 0) return 0;
        checkout.finish(order, true);
        var change = new OmsOrder();
        change.setId(orderId);
        change.setStatus(1);
        change.setPaymentTime(LocalDateTime.now());
        change.setPayType(payType);
        orderMapper.updateById(change);
        insertOperateHistory(orderId, 1, "支付成功", "系统");
        return 1;
    }

    @Override
    @Transactional
    public int cancelTimeOutOrder() {
        // 获取订单超时设置
        OmsOrderSetting setting = orderSettingMapper.selectById(1L);
        int overtime =
                setting != null && setting.getNormalOrderOvertime() != null
                        ? setting.getNormalOrderOvertime()
                        : 60;

        // 查询超时未支付订单
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(overtime);
        List<OmsOrder> timeoutOrders =
                orderMapper.selectList(
                        new LambdaQueryWrapper<OmsOrder>()
                                .eq(OmsOrder::getStatus, 0) // 待付款
                                .isNull(OmsOrder::getPaymentId)
                                .le(OmsOrder::getCreateTime, deadline)
                                .orderByAsc(OmsOrder::getId)
                                .last("LIMIT 100"));
        if (timeoutOrders.isEmpty()) return 0;

        int count = 0;
        for (var order : timeoutOrders) count += cancelOrder(order.getId());
        return count;
    }

    @Override
    @Transactional
    public int cancelOrder(Long orderId) {
        return cancelOrder(orderId, null);
    }

    @Override
    @Transactional
    public int cancelOrder(Long orderId, Long memberId) {
        var order = lockOrder(orderId);
        if (order == null
                || order.getStatus() != 0
                || memberId != null && !memberId.equals(order.getMemberId())) return 0;
        // 已交给支付渠道的订单，由支付对账确认关闭后再释放预留。
        if (order.getPaymentId() != null && !order.getPaymentId().isBlank()) return 0;
        checkout.finish(order, false);
        var change = new OmsOrder();
        change.setId(orderId);
        change.setStatus(4);
        orderMapper.updateById(change);
        insertOperateHistory(orderId, 4, "取消订单", memberId == null ? "系统" : "用户");
        return 1;
    }

    @Override
    public Page<OmsOrderDetail> list(Long memberId, Integer status, Integer pageNum, Integer pageSize) {
        Page<OmsOrder> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<OmsOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(OmsOrder::getMemberId, memberId);
        wrapper.eq(OmsOrder::getDeleteStatus, 0);
        if (status != null) {
            wrapper.eq(OmsOrder::getStatus, status);
        }
        wrapper.orderByDesc(OmsOrder::getCreateTime);
        Page<OmsOrder> orderPage = orderMapper.selectPage(page, wrapper);

        // 批量查订单项，避免 N+1
        List<OmsOrder> orders = orderPage.getRecords();
        List<OmsOrderDetail> detailList = new ArrayList<>();
        if (!orders.isEmpty()) {
            List<Long> orderIds = orders.stream().map(OmsOrder::getId).collect(Collectors.toList());
            List<OmsOrderItem> allItems = orderItemMapper.selectList(
                    new LambdaQueryWrapper<OmsOrderItem>().in(OmsOrderItem::getOrderId, orderIds));
            Map<Long, List<OmsOrderItem>> itemMap = allItems.stream()
                    .collect(Collectors.groupingBy(OmsOrderItem::getOrderId));
            for (OmsOrder order : orders) {
                OmsOrderDetail detail = new OmsOrderDetail();
                BeanUtils.copyProperties(order, detail);
                detail.setOrderItemList(itemMap.getOrDefault(order.getId(), List.of()));
                detailList.add(detail);
            }
        }

        Page<OmsOrderDetail> detailPage = new Page<>(orderPage.getCurrent(), orderPage.getSize(), orderPage.getTotal());
        detailPage.setRecords(detailList);
        return detailPage;
    }

    @Override
    public OmsOrderDetail detail(Long orderId, Long memberId) {
        OmsOrder order = orderMapper.selectById(orderId);
        if (order == null || !order.getMemberId().equals(memberId)) {
            return null; // 订单不存在或不属于当前用户
        }
        OmsOrderDetail detail = new OmsOrderDetail();
        BeanUtils.copyProperties(order, detail);
        List<OmsOrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<OmsOrderItem>().eq(OmsOrderItem::getOrderId, orderId));
        detail.setOrderItemList(items);
        return detail;
    }

    @Override
    @Transactional
    public int confirmReceiveOrder(Long orderId, Long memberId) {
        OmsOrder order = lockOrder(orderId);
        if (order == null || !order.getMemberId().equals(memberId)) {
            return 0; // 订单不存在或不属于当前用户
        }
        if (order.getStatus() != 2) {
            return 0; // 只有已发货订单可以确认收货
        }
        order.setStatus(3); // 已完成
        order.setConfirmStatus(1);
        order.setReceiveTime(LocalDateTime.now());
        orderMapper.updateById(order);
        insertOperateHistory(orderId, 3, "用户确认收货", "用户");
        return 1;
    }

    @Override
    @Transactional
    public int deleteOrder(Long orderId, Long memberId) {
        OmsOrder order = orderMapper.selectById(orderId);
        if (order == null || !order.getMemberId().equals(memberId)) {
            return 0; // 订单不存在或不属于当前用户
        }
        if (order.getStatus() != 3 && order.getStatus() != 4) return 0;
        return orderMapper.update(
                null,
                new LambdaUpdateWrapper<OmsOrder>()
                        .eq(OmsOrder::getId, orderId)
                        .eq(OmsOrder::getMemberId, memberId)
                        .in(OmsOrder::getStatus, 3, 4)
                        .set(OmsOrder::getDeleteStatus, 1));
    }

    private void insertOperateHistory(Long orderId, Integer orderStatus, String note, String operateMan) {
        OmsOrderOperateHistory history = new OmsOrderOperateHistory();
        history.setOrderId(orderId);
        history.setOrderStatus(orderStatus);
        history.setNote(note);
        history.setOperateMan(operateMan);
        history.setCreateTime(LocalDateTime.now());
        operateHistoryMapper.insert(history);
    }
}
