package com.mall.app.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mall.common.exception.ApiException;
import com.mall.module.order.entity.OmsOrder;
import com.mall.module.order.mapper.OmsOrderMapper;
import com.mall.module.order.service.PortalOrderService;
import com.mall.module.payment.entity.OmsPaymentLog;
import com.mall.module.payment.mapper.OmsPaymentLogMapper;
import com.mall.module.payment.service.AlipayGateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class OrderPayments {
    public record Result(
            boolean paid, String mode, String payUrl, String outTradeNo, int payStatus) {}

    private final PortalOrderService orders;
    private final OmsOrderMapper mapper;
    private final OmsPaymentLogMapper logs;
    private final Optional<AlipayGateway> gateway;
    private final String mode;

    public OrderPayments(
            PortalOrderService orders,
            OmsOrderMapper mapper,
            OmsPaymentLogMapper logs,
            Optional<AlipayGateway> gateway,
            @Value("${mall.payment.mode:disabled}") String mode) {
        this.orders = orders;
        this.mapper = mapper;
        this.logs = logs;
        this.gateway = gateway;
        this.mode = mode;
    }

    private OmsOrder owned(long member, long id) {
        var order = orders.lockOrder(id);
        if (order == null
                || !order.getMemberId().equals(member)
                || Integer.valueOf(1).equals(order.getDeleteStatus()))
            throw new ApiException("找不到订单");
        return order;
    }

    private Result state(OmsOrder order, String url) {
        boolean paid =
                order.getPaymentTime() != null || order.getStatus() >= 1 && order.getStatus() <= 3;
        return new Result(paid, mode, url, order.getPaymentId(), paid ? 1 : 0);
    }

    private OmsPaymentLog attempt(OmsOrder order) {
        var log =
                logs.selectOne(
                        new LambdaQueryWrapper<OmsPaymentLog>()
                                .eq(OmsPaymentLog::getOrderId, order.getId())
                                .eq(OmsPaymentLog::getOrderSn, order.getPaymentId())
                                .last("FOR UPDATE"));
        if (log == null) throw new ApiException("找不到支付记录");
        return log;
    }

    @Transactional
    public Result create(long member, long id, int type) {
        var order = owned(member, id);
        if (state(order, null).paid()) return state(order, null);
        if (order.getStatus() != 0
                || order.getPayAmount() == null
                || order.getPayAmount().signum() < 0) throw new ApiException("该订单无法支付");
        boolean free = order.getPayAmount().signum() == 0;
        if (!free && (type != 1 || !("mock".equals(mode) || gateway.isPresent())))
            throw new ApiException("尚未配置此支付渠道");
        if (order.getPaymentId() == null) {
            var detail = orders.detail(id, member);
            if (detail == null
                    || detail.getOrderItemList() == null
                    || detail.getOrderItemList().isEmpty())
                throw new ApiException("订单缺少商品明细，无法发起支付");
            var reference = "NM" + id + "_" + UUID.randomUUID().toString().replace("-", "");
            order.setPaymentId(reference);
            mapper.update(
                    null,
                    new LambdaUpdateWrapper<OmsOrder>()
                            .eq(OmsOrder::getId, id)
                            .set(OmsOrder::getPaymentId, reference));
            var log = new OmsPaymentLog();
            log.setOrderId(id);
            log.setOrderSn(reference);
            log.setPayType(type);
            log.setTotalAmount(order.getPayAmount());
            log.setPayStatus(0);
            log.setCreateTime(LocalDateTime.now());
            log.setCallbackContent(free ? "free" : mode);
            logs.insert(log);
        }
        var log = attempt(order);
        if (free || "mock".equals(mode) && "mock".equals(log.getCallbackContent())) {
            settle(order, log, free ? "FREE" : "MOCK", free ? 0 : type);
            return state(order, null);
        }
        if (!"alipay".equals(log.getCallbackContent())) throw new ApiException("请使用订单原支付渠道");
        var expires = log.getCreateTime().plusMinutes(15);
        if (!LocalDateTime.now().isBefore(expires)) throw new ApiException("支付链接已过期，请刷新订单状态");
        var payUrl =
                channel()
                        .paymentUrl(
                                order.getId(), order.getPaymentId(), log.getTotalAmount(), expires);
        return state(order, payUrl);
    }

    private AlipayGateway channel() {
        return gateway.orElseThrow(() -> new ApiException("支付宝未配置"));
    }

    private void settle(OmsOrder order, OmsPaymentLog log, String trade, int type) {
        if (log.getPayStatus() == 1) {
            if (!trade.equals(log.getTradeNo())) throw new ApiException("交易编号不一致");
            return;
        }
        if (orders.paySuccess(order.getId(), type) != 1) throw new ApiException("订单状态已变更");
        order.setStatus(1);
        log.setTradeNo(trade);
        log.setPayStatus(1);
        log.setCallbackTime(LocalDateTime.now());
        logs.updateById(log);
    }

    private void accept(OmsOrder order, OmsPaymentLog log, AlipayGateway.Trade trade) {
        if (!"alipay".equals(log.getCallbackContent())
                || !Objects.equals(order.getPaymentId(), trade.reference())
                || trade.amount() == null
                || trade.tradeNo() == null
                || trade.tradeNo().isBlank()
                || log.getTotalAmount().compareTo(trade.amount()) != 0
                || order.getPayAmount().compareTo(trade.amount()) != 0)
            throw new ApiException("支付宝交易信息不匹配");
        settle(order, log, trade.tradeNo(), 1);
    }

    @Transactional
    public void notify(Map<String, String> fields) {
        var trade = channel().notification(fields);
        if (!trade.paid()) return;
        var reference = trade.reference();
        if (reference == null || !reference.matches("NM[0-9]{1,19}_[a-f0-9]{32}"))
            throw new ApiException("支付编号无效");
        long id = Long.parseLong(reference.substring(2, reference.indexOf('_')));
        var order = orders.lockOrder(id);
        if (order == null) throw new ApiException("支付订单不存在");
        accept(order, attempt(order), trade);
    }

    @Transactional
    public Result query(long member, long id) {
        var order = owned(member, id);
        if (order.getStatus() == 0 && order.getPaymentId() != null && gateway.isPresent())
            reconcile(order, false);
        return state(order, null);
    }

    @Transactional
    public boolean cancel(long member, long id) {
        var order = owned(member, id);
        if (order.getStatus() == 4) return true;
        if (order.getStatus() != 0) return false;
        if (order.getPaymentId() != null) return reconcile(order, true);
        return orders.cancelOrder(id, member) > 0;
    }

    private boolean reconcile(OmsOrder order, boolean cancel) {
        var log = attempt(order);
        var trade = channel().query(order.getPaymentId());
        if (trade.paid()) {
            accept(order, log, trade);
            return false;
        }
        boolean expired = LocalDateTime.now().isAfter(log.getCreateTime().plusMinutes(16));
        boolean closed =
                "TRADE_CLOSED".equals(trade.state()) || expired && "MISSING".equals(trade.state());
        if (!closed && (cancel || expired) && "WAIT_BUYER_PAY".equals(trade.state()))
            closed = channel().close(order.getPaymentId());
        if (!closed) return false;
        mapper.update(
                null,
                new LambdaUpdateWrapper<OmsOrder>()
                        .eq(OmsOrder::getId, order.getId())
                        .set(OmsOrder::getPaymentId, null));
        order.setPaymentId(null);
        if (orders.cancelOrder(order.getId()) != 1) throw new ApiException("订单关单失败");
        order.setStatus(4);
        return true;
    }
}
