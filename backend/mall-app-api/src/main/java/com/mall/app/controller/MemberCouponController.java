package com.mall.app.controller;

import com.mall.common.api.CommonResult;
import com.mall.module.marketing.entity.SmsCoupon;
import com.mall.module.marketing.service.CheckoutCoupons;
import com.mall.module.marketing.service.CouponService;
import com.mall.module.member.entity.UmsMember;
import com.mall.module.member.service.MemberService;
import com.mall.module.order.dto.CheckoutRequest;
import com.mall.module.order.service.CheckoutService;
import com.mall.module.product.service.ProductService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 会员优惠券 — V2 完全缺失，V3 新增
 */
@Tag(name = "MemberCoupon", description = "优惠券")
@RestController
@RequestMapping("/member/coupon")
public class MemberCouponController {

    private final CouponService couponService;
    private final MemberService memberService;
    private final CheckoutService checkout;
    private final CheckoutCoupons offers;
    private final ProductService products;

    public MemberCouponController(
            CouponService couponService,
            MemberService memberService,
            CheckoutService checkout,
            CheckoutCoupons offers,
            ProductService products) {
        this.offers = offers;
        this.products = products;
        this.couponService = couponService;
        this.memberService = memberService;
        this.checkout = checkout;
    }

    private Long getCurrentMemberId() {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        UmsMember member = memberService.getMemberByUsername(username);
        return member.getId();
    }

    @Operation(summary = "领取优惠券")
    @PostMapping("/add/{couponId}")
    public CommonResult<Integer> add(@PathVariable Long couponId) {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        UmsMember member = memberService.getMemberByUsername(username);
        int count =
                couponService.receive(
                        couponId, member.getId(), member.getNickname(), member.getMemberLevelId());
        return count > 0 ? CommonResult.success(count) : CommonResult.failed("优惠券不可领取或已达到限领张数");
    }

    @Operation(summary = "我的优惠券列表")
    @GetMapping("/list")
    public CommonResult<List<SmsCoupon>> list(@RequestParam(required = false) Integer useStatus) {
        List<SmsCoupon> couponList = couponService.listByMember(getCurrentMemberId(), useStatus);
        return CommonResult.success(couponList);
    }

    @GetMapping("/listByProduct/{productId}")
    public CommonResult<?> forProduct(@PathVariable long productId) {
        var product = products.getById(productId);
        if (product == null
                || !Integer.valueOf(1).equals(product.getPublishStatus())
                || !Integer.valueOf(0).equals(product.getDeleteStatus())) {
            return CommonResult.success(List.of());
        }
        return CommonResult.success(offers.forProduct(productId, product.getProductCategoryId()));
    }

    @GetMapping("/wallet")
    public CommonResult<?> wallet(@RequestParam(defaultValue = "0") int useStatus) {
        return CommonResult.success(offers.wallet(getCurrentMemberId(), useStatus));
    }

    @Operation(summary = "当前购物车可用优惠券列表")
    @GetMapping("/list/cart/{type}")
    public CommonResult<List<SmsCoupon>> listCart(@PathVariable Integer type) {
        long member = getCurrentMemberId();
        var criteria = new CheckoutRequest(null, null, null, null, null, null, null, null);
        var ids =
                checkout.confirm(member, criteria).couponHistoryDetailList().stream()
                        .map(CheckoutCoupons.Offer::couponId)
                        .collect(Collectors.toSet());
        return CommonResult.success(
                couponService.listByMember(member, 0).stream()
                        .filter(c -> ids.contains(c.getId()) == (type == 0))
                        .toList());
    }

    @Operation(summary = "优惠券历史")
    @GetMapping("/listHistory")
    public CommonResult<List<SmsCoupon>> listHistory(@RequestParam(required = false) Integer useStatus) {
        List<SmsCoupon> couponList = couponService.listByMember(getCurrentMemberId(), useStatus);
        return CommonResult.success(couponList);
    }
}
