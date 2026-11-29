package com.mall.module.order.dto;

import java.math.BigDecimal;
import java.util.List;

public record CheckoutRequest(
        List<Long> cartIds,
        Long memberReceiveAddressId,
        Long couponId,
        Long couponHistoryId,
        Integer useIntegration,
        String note,
        String requestKey,
        BigDecimal expectedPayAmount) {}
