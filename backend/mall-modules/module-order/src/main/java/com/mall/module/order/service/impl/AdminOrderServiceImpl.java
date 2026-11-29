package com.mall.module.order.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mall.common.exception.ApiException;
import com.mall.module.order.dto.OmsMoneyInfoParam;
import com.mall.module.order.dto.OmsOrderDeliveryParam;
import com.mall.module.order.dto.OmsOrderDetail;
import com.mall.module.order.dto.OmsOrderQueryParam;
import com.mall.module.order.dto.OmsReceiverInfoParam;
import com.mall.module.order.entity.OmsOrder;
import com.mall.module.order.entity.OmsOrderItem;
import com.mall.module.order.entity.OmsOrderOperateHistory;
import com.mall.module.order.mapper.OmsOrderItemMapper;
import com.mall.module.order.mapper.OmsOrderMapper;
import com.mall.module.order.mapper.OmsOrderOperateHistoryMapper;
import com.mall.module.order.service.AdminOrderService;
import com.mall.module.order.service.PortalOrderService;

import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Service
public class AdminOrderServiceImpl implements AdminOrderService {

    private final PortalOrderService lifecycle;
    private final OmsOrderMapper orderMapper;
    private final OmsOrderItemMapper orderItemMapper;
    private final OmsOrderOperateHistoryMapper operateHistoryMapper;

    public AdminOrderServiceImpl(
            OmsOrderMapper orderMapper,
            OmsOrderItemMapper orderItemMapper,
            OmsOrderOperateHistoryMapper operateHistoryMapper,
            PortalOrderService lifecycle) {
        this.lifecycle = lifecycle;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.operateHistoryMapper = operateHistoryMapper;
    }

    @Override
    public Page<OmsOrder> list(OmsOrderQueryParam queryParam, Integer pageNum, Integer pageSize) {
        Page<OmsOrder> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<OmsOrder> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(queryParam.getOrderSn())) {
            wrapper.eq(OmsOrder::getOrderSn, queryParam.getOrderSn());
        }
        if (queryParam.getStatus() != null) {
            wrapper.eq(OmsOrder::getStatus, queryParam.getStatus());
        }
        if (queryParam.getOrderType() != null) {
            wrapper.eq(OmsOrder::getOrderType, queryParam.getOrderType());
        }
        if (queryParam.getSourceType() != null) {
            wrapper.eq(OmsOrder::getSourceType, queryParam.getSourceType());
        }
        if (StringUtils.hasText(queryParam.getReceiverKeyword())) {
            wrapper.and(w -> w.like(OmsOrder::getReceiverName, queryParam.getReceiverKeyword())
                    .or().like(OmsOrder::getReceiverPhone, queryParam.getReceiverKeyword()));
        }
        wrapper.orderByDesc(OmsOrder::getCreateTime);
        return orderMapper.selectPage(page, wrapper);
    }

    @Override
    public OmsOrderDetail detail(Long id) {
        OmsOrder order = orderMapper.selectById(id);
        if (order == null) return null;
        OmsOrderDetail detail = new OmsOrderDetail();
        BeanUtils.copyProperties(order, detail);
        List<OmsOrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<OmsOrderItem>().eq(OmsOrderItem::getOrderId, id));
        detail.setOrderItemList(items);
        return detail;
    }

    @Override
    @Transactional
    public int delivery(List<OmsOrderDeliveryParam> deliveryParams) {
        int count = 0;
        for (OmsOrderDeliveryParam param : deliveryParams) {
            OmsOrder order = new OmsOrder();
            order.setId(param.getOrderId());
            order.setDeliveryCompany(param.getDeliveryCompany());
            order.setDeliverySn(param.getDeliverySn());
            order.setDeliveryTime(LocalDateTime.now());
            order.setStatus(2); // 已发货
            if (orderMapper.update(
                            order,
                            new LambdaUpdateWrapper<OmsOrder>()
                                    .eq(OmsOrder::getId, param.getOrderId())
                                    .eq(OmsOrder::getStatus, 1))
                    != 1) throw new ApiException("只有待发货订单可以发货");
            // 记录操作历史
            insertOperateHistory(param.getOrderId(), 2, "发货", "后台管理员");
            count++;
        }
        return count;
    }

    @Override
    @Transactional
    public int close(List<Long> ids, String note) {
        int count = 0;
        for (Long id : ids) {
            if (lifecycle.cancelOrder(id) == 0) throw new ApiException("订单已有支付或已变更，无法关闭");
            count++;
        }
        return count;
    }

    @Override
    public int delete(List<Long> ids) {
        return orderMapper.update(
                null,
                new LambdaUpdateWrapper<OmsOrder>()
                        .in(OmsOrder::getId, ids)
                        .in(OmsOrder::getStatus, 3, 4)
                        .set(OmsOrder::getDeleteStatus, 1));
    }

    @Override
    @Transactional
    public int updateReceiverInfo(OmsReceiverInfoParam param) {
        OmsOrder order = new OmsOrder();
        order.setId(param.getOrderId());
        order.setReceiverName(param.getReceiverName());
        order.setReceiverPhone(param.getReceiverPhone());
        order.setReceiverPostCode(param.getReceiverPostCode());
        order.setReceiverProvince(param.getReceiverProvince());
        order.setReceiverCity(param.getReceiverCity());
        order.setReceiverRegion(param.getReceiverRegion());
        order.setReceiverDetailAddress(param.getReceiverDetailAddress());
        order.setModifyTime(LocalDateTime.now());
        int count = orderMapper.updateById(order);
        insertOperateHistory(param.getOrderId(), param.getStatus(), "修改收货人信息", "后台管理员");
        return count;
    }

    @Override
    @Transactional
    public int updateMoneyInfo(OmsMoneyInfoParam param) {
        var previous = lifecycle.lockOrder(param.getOrderId());
        if (previous == null
                || previous.getStatus() != 0
                || previous.getPaymentId() != null
                || previous.getPayAmount() == null) throw new ApiException("仅未发起支付的待付款订单可以改价");
        var zero = BigDecimal.ZERO;
        var oldFreight = Objects.requireNonNullElse(previous.getFreightAmount(), zero);
        var oldDiscount = Objects.requireNonNullElse(previous.getDiscountAmount(), zero);
        var freight = Objects.requireNonNullElse(param.getFreightAmount(), oldFreight);
        var discount = Objects.requireNonNullElse(param.getDiscountAmount(), oldDiscount);
        var payable =
                previous.getPayAmount()
                        .subtract(oldFreight)
                        .add(freight)
                        .add(oldDiscount)
                        .subtract(discount);
        if (freight.signum() < 0 || discount.signum() < 0 || payable.signum() < 0)
            throw new ApiException("费用或应付金额无效");
        OmsOrder order = new OmsOrder();
        order.setId(param.getOrderId());
        order.setFreightAmount(freight);
        order.setDiscountAmount(discount);
        order.setPayAmount(payable);
        order.setModifyTime(LocalDateTime.now());
        int count = orderMapper.updateById(order);
        insertOperateHistory(param.getOrderId(), param.getStatus(), "修改费用信息", "后台管理员");
        return count;
    }

    @Override
    @Transactional
    public int updateNote(Long id, String note, Integer status) {
        OmsOrder order = new OmsOrder();
        order.setId(id);
        order.setNote(note);
        order.setModifyTime(LocalDateTime.now());
        int count = orderMapper.updateById(order);
        insertOperateHistory(id, status, note, "后台管理员");
        return count;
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
