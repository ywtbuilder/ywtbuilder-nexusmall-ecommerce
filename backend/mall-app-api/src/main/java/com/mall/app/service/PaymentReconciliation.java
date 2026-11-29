package com.mall.app.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mall.module.order.entity.OmsOrder;
import com.mall.module.order.mapper.OmsOrderMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "mall.payment.mode", havingValue = "alipay")
public class PaymentReconciliation {
    private final OmsOrderMapper orders;
    private final OrderPayments payments;
    private long cursor;

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void checkPending() {
        var batch =
                orders.selectList(
                        new LambdaQueryWrapper<OmsOrder>()
                                .select(OmsOrder::getId, OmsOrder::getMemberId)
                                .eq(OmsOrder::getStatus, 0)
                                .isNotNull(OmsOrder::getPaymentId)
                                .gt(OmsOrder::getId, cursor)
                                .orderByAsc(OmsOrder::getId)
                                .last("LIMIT 25"));
        for (var order : batch) {
            try {
                payments.query(order.getMemberId(), order.getId());
            } catch (RuntimeException e) {
                log.warn("订单 {} 支付状态尚未核实", order.getId(), e);
            }
        }
        cursor = batch.size() < 25 ? 0 : batch.get(batch.size() - 1).getId();
    }
}
