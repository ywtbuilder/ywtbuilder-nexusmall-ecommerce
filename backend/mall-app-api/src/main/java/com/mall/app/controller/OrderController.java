package com.mall.app.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mall.app.service.OrderPayments;
import com.mall.common.api.CommonPage;
import com.mall.common.api.CommonResult;
import com.mall.module.member.entity.UmsMember;
import com.mall.module.member.service.MemberService;
import com.mall.module.order.dto.CheckoutRequest;
import com.mall.module.order.dto.OmsOrderDetail;
import com.mall.module.order.entity.OmsOrder;
import com.mall.module.order.service.CheckoutService;
import com.mall.module.order.service.PortalOrderService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 订单
 */
@Tag(name = "Order", description = "订单")
@RestController
@RequestMapping("/order")
public class OrderController {

    private final PortalOrderService portalOrderService;
    private final MemberService memberService;
    private final CheckoutService checkout;
    private final OrderPayments payments;

    public OrderController(
            PortalOrderService portalOrderService,
            MemberService memberService,
            CheckoutService checkout,
            OrderPayments payments) {
        this.portalOrderService = portalOrderService;
        this.memberService = memberService;
        this.checkout = checkout;
        this.payments = payments;
    }

    private Long getCurrentMemberId() {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        UmsMember member = memberService.getMemberByUsername(username);
        return member.getId();
    }

    @Operation(summary = "确认下单页数据")
    @GetMapping("/confirm")
    public CommonResult<CheckoutService.Confirmation> confirm(
            @RequestParam(required = false) List<Long> cartIds,
            @RequestParam(required = false) Long couponHistoryId,
            @RequestParam(required = false) Long couponId,
            @RequestParam(required = false) Integer useIntegration) {
        return CommonResult.success(
                checkout.confirm(
                        getCurrentMemberId(),
                        new CheckoutRequest(
                                cartIds,
                                null,
                                couponId,
                                couponHistoryId,
                                useIntegration,
                                null,
                                null,
                                null)));
    }

    @Operation(summary = "生成订单")
    @PostMapping("/generateOrder")
    public CommonResult<OmsOrder> generateOrder(@RequestBody CheckoutRequest request) {
        return CommonResult.success(checkout.place(getCurrentMemberId(), request));
    }

    @Operation(summary = "支付成功回调")
    @PostMapping("/paySuccess")
    public CommonResult<Integer> paySuccess(@RequestParam Long orderId,
                                            @RequestParam Integer payType) {
        var state = payments.query(getCurrentMemberId(), orderId);
        return state.paid() ? CommonResult.success(1) : CommonResult.failed("支付尚未确认");
    }

    @Operation(summary = "用户取消订单")
    @PostMapping("/cancelUserOrder")
    public CommonResult<Void> cancelUserOrder(@RequestParam Long orderId) {
        Long memberId = getCurrentMemberId();
        if (!payments.cancel(memberId, orderId)) return CommonResult.failed("订单未能取消，请刷新支付状态");
        return CommonResult.success(null);
    }

    @Operation(summary = "订单列表（含订单项）")
    @GetMapping("/list")
    public CommonResult<CommonPage<OmsOrderDetail>> list(
            @RequestParam(required = false) Integer status,
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "5") Integer pageSize) {
        Long memberId = getCurrentMemberId();
        Page<OmsOrderDetail> page = portalOrderService.list(memberId, status, pageNum, pageSize);
        return CommonResult.success(CommonPage.from(page));
    }

    @Operation(summary = "订单详情")
    @GetMapping("/detail/{orderId}")
    public CommonResult<OmsOrderDetail> detail(@PathVariable Long orderId) {
        Long memberId = getCurrentMemberId();
        OmsOrderDetail orderDetail = portalOrderService.detail(orderId, memberId);
        return CommonResult.success(orderDetail);
    }

    @Operation(summary = "确认收货")
    @PostMapping("/confirmReceiveOrder")
    public CommonResult<Void> confirmReceiveOrder(@RequestParam Long orderId) {
        Long memberId = getCurrentMemberId();
        return portalOrderService.confirmReceiveOrder(orderId, memberId) > 0
                ? CommonResult.success(null)
                : CommonResult.failed("订单无法确认收货");
    }

    @Operation(summary = "删除订单")
    @PostMapping("/deleteOrder")
    public CommonResult<Void> deleteOrder(@RequestParam Long orderId) {
        Long memberId = getCurrentMemberId();
        return portalOrderService.deleteOrder(orderId, memberId) > 0
                ? CommonResult.success(null)
                : CommonResult.failed("订单无法删除");
    }

    @Operation(summary = "自动取消超时订单（内部调用）")
    @PostMapping("/cancelTimeOutOrder")
    public CommonResult<Integer> cancelTimeOutOrder() {
        int count = portalOrderService.cancelTimeOutOrder();
        return CommonResult.success(count);
    }
}
