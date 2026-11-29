package com.mall.app.controller;

import com.mall.app.service.OrderPayments;
import com.mall.common.api.CommonResult;
import com.mall.module.member.service.MemberService;

import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 支付管理 — V2 完全缺失，V3 新增
 */
@Tag(name = "Payment", description = "支付")
@RestController
@RequestMapping("/payment")
public class PaymentController {

    private final OrderPayments payments;
    private final MemberService members;

    public PaymentController(OrderPayments payments, MemberService members) {
        this.payments = payments;
        this.members = members;
    }

    private long member() {
        return members.getMemberByUsername(
                        SecurityContextHolder.getContext().getAuthentication().getName())
                .getId();
    }

    @PostMapping("/create")
    public CommonResult<OrderPayments.Result> create(
            @RequestParam Long orderId, @RequestParam Integer payType) {
        return CommonResult.success(payments.create(member(), orderId, payType));
    }

    @PostMapping(
            value = "/notify",
            consumes = "application/x-www-form-urlencoded",
            produces = "text/plain")
    public String notify(@RequestParam Map<String, String> fields) {
        try {
            payments.notify(fields);
            return "success";
        } catch (RuntimeException ex) {
            return "failure";
        }
    }

    @GetMapping("/query")
    public CommonResult<OrderPayments.Result> query(@RequestParam Long orderId) {
        return CommonResult.success(payments.query(member(), orderId));
    }
}
