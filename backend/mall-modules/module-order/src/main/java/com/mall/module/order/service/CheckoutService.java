package com.mall.module.order.service;

import static java.math.BigDecimal.ZERO;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mall.common.exception.ApiException;
import com.mall.module.cart.entity.OmsCartItem;
import com.mall.module.cart.service.CartCheckout;
import com.mall.module.cart.service.CartService;
import com.mall.module.marketing.service.CheckoutCoupons;
import com.mall.module.marketing.service.FlashOffers;
import com.mall.module.member.checkout.MemberCheckout;
import com.mall.module.member.entity.UmsMember;
import com.mall.module.member.entity.UmsMemberReceiveAddress;
import com.mall.module.order.dto.CheckoutRequest;
import com.mall.module.order.entity.OmsOrder;
import com.mall.module.order.entity.OmsOrderItem;
import com.mall.module.order.mapper.OmsOrderItemMapper;
import com.mall.module.order.mapper.OmsOrderMapper;
import com.mall.module.product.service.CatalogPromotions;
import com.mall.module.product.service.CheckoutInventory;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CheckoutService {
    private final CartCheckout carts;
    private final CartService cartService;
    private final CheckoutInventory inventory;
    private final CatalogPromotions promotions;
    private final MemberCheckout members;
    private final CheckoutCoupons coupons;
    private final FlashOffers flash;
    private final OmsOrderMapper orders;
    private final OmsOrderItemMapper items;
    private final JdbcTemplate jdbc;

    private record Line(
            OmsCartItem cart,
            OmsOrderItem item,
            CheckoutInventory.Item catalog,
            FlashOffers.Offer sale,
            BigDecimal subtotal) {}

    public record Amount(
            BigDecimal totalAmount,
            BigDecimal freightAmount,
            BigDecimal promotionAmount,
            BigDecimal couponAmount,
            BigDecimal integrationAmount,
            BigDecimal payAmount) {}

    public record Confirmation(
            List<OmsCartItem> cartPromotionItemList,
            List<UmsMemberReceiveAddress> memberReceiveAddressList,
            List<CheckoutCoupons.Offer> couponHistoryDetailList,
            MemberCheckout.PointsRule integrationConsumeSetting,
            int memberIntegration,
            Amount calcAmount,
            long memberId) {
        public List<OmsCartItem> getCartList() {
            return cartPromotionItemList;
        }
    }

    private record Quote(
            List<Line> lines, CheckoutCoupons.Offer selected, Confirmation confirmation) {}

    private static BigDecimal eligible(Line line, CheckoutCoupons.Offer offer) {
        return offer.matches(line.cart.getProductId(), line.cart.getProductCategoryId())
                ? line.subtotal
                : ZERO;
    }

    private List<Line> lines(UmsMember member, List<Long> ids, boolean lock) {
        var result = new ArrayList<Line>();
        var sales = new HashMap<Long, FlashOffers.Offer>();
        var selection = carts.selected(member.getId(), ids, lock);
        flash.forProducts(selection.stream().map(OmsCartItem::getProductId).distinct().toList())
                .forEach(s -> sales.putIfAbsent(s.productId(), s));
        for (var cart : selection) {
            int qty = cart.getQuantity() == null ? 0 : cart.getQuantity();
            var catalog = inventory.item(cart.getProductId(), cart.getProductSkuId(), qty, lock);
            var product = catalog.product();
            var sku = catalog.sku();
            var sale = sales.get(product.getId());
            if (sale != null && sale.price().compareTo(catalog.price()) > 0) sale = null;
            var price = sale == null ? catalog.price() : catalog.price().min(sale.price());
            cart.setProductName(product.getName());
            cart.setProductCategoryId(product.getProductCategoryId());
            cart.setProductPic(
                    sku != null && sku.getPic() != null && !sku.getPic().isBlank()
                            ? sku.getPic()
                            : product.getPic());
            cart.setPrice(price);
            var item = new OmsOrderItem();
            item.setProductId(product.getId());
            item.setProductName(product.getName());
            item.setProductSn(product.getProductSn());
            item.setProductBrand(product.getBrandName());
            item.setProductCategoryId(product.getProductCategoryId());
            item.setProductPic(cart.getProductPic());
            item.setProductSkuId(cart.getProductSkuId());
            item.setProductSkuCode(sku == null ? null : sku.getSkuCode());
            item.setProductAttr(sku == null ? null : sku.getSpData());
            item.setProductQuantity(qty);
            item.setProductPrice(catalog.price());
            item.setPromotionAmount(
                    catalog.price().subtract(price).multiply(BigDecimal.valueOf(qty)));
            item.setPromotionName(sale == null ? null : "限时秒杀");
            result.add(
                    new Line(cart, item, catalog, sale, price.multiply(BigDecimal.valueOf(qty))));
        }
        var net = new HashMap<Long, BigDecimal>();
        result.stream()
                .filter(
                        line ->
                                line.sale == null
                                        && line.catalog.product().getPromotionType() != null
                                        && line.catalog.product().getPromotionType() > 0)
                .collect(Collectors.groupingBy(line -> line.cart.getProductId()))
                .values()
                .forEach(
                        group -> {
                            var rows =
                                    group.stream()
                                            .map(
                                                    l ->
                                                            new CatalogPromotions.Entry(
                                                                    l.cart.getId(),
                                                                    l.catalog.price(),
                                                                    l.catalog.sku() == null
                                                                            ? null
                                                                            : l.catalog
                                                                                    .sku()
                                                                                    .getPromotionPrice(),
                                                                    l.cart.getQuantity()))
                                            .toList();
                            net.putAll(
                                    promotions.subtotals(
                                            group.get(0).catalog.product(),
                                            member.getMemberLevelId(),
                                            rows));
                        });
        return result.stream()
                .map(
                        l -> {
                            var subtotal = net.getOrDefault(l.cart.getId(), l.subtotal);
                            l.cart.setCheckoutSubtotal(subtotal);
                            if (subtotal.compareTo(l.subtotal) == 0) return l;
                            l.item.setPromotionAmount(l.subtotal.subtract(subtotal));
                            l.item.setPromotionName("商品促销");
                            return new Line(l.cart, l.item, l.catalog, l.sale, subtotal);
                        })
                .toList();
    }

    private Quote quote(UmsMember member, CheckoutRequest request, boolean lock) {
        var lines = lines(member, request.cartIds(), lock);
        var subtotal = lines.stream().map(Line::subtotal).reduce(ZERO, BigDecimal::add);
        var promotion =
                lines.stream().map(l -> l.item.getPromotionAmount()).reduce(ZERO, BigDecimal::add);
        var options =
                coupons.owned(member.getId()).stream()
                        .filter(
                                offer -> {
                                    var sum =
                                            lines.stream()
                                                    .map(l -> eligible(l, offer))
                                                    .reduce(ZERO, BigDecimal::add);
                                    return sum.signum() > 0 && sum.compareTo(offer.minPoint()) >= 0;
                                })
                        .toList();
        CheckoutCoupons.Offer selected = null;
        BigDecimal couponAmount = ZERO;
        if (request.couponHistoryId() != null || request.couponId() != null) {
            selected =
                    options.stream()
                            .filter(
                                    o ->
                                            request.couponHistoryId() != null
                                                    ? o.historyId() == request.couponHistoryId()
                                                    : o.couponId() == request.couponId())
                            .findFirst()
                            .orElseThrow(() -> new ApiException("所选优惠券不可用于这些商品"));
            var offer = selected;
            couponAmount =
                    offer.couponAmount()
                            .min(
                                    lines.stream()
                                            .map(l -> eligible(l, offer))
                                            .reduce(ZERO, BigDecimal::add));
        }
        int balance = member.getIntegration() == null ? 0 : member.getIntegration();
        var rules = members.rules();
        int points = request.useIntegration() == null ? 0 : request.useIntegration();
        var afterCoupon = subtotal.subtract(couponAmount);
        var pointAmount = rules.discount(points, balance, afterCoupon, selected != null);
        var amount =
                new Amount(
                        subtotal.add(promotion),
                        ZERO,
                        promotion,
                        couponAmount,
                        pointAmount,
                        afterCoupon.subtract(pointAmount));
        return new Quote(
                lines,
                selected,
                new Confirmation(
                        lines.stream().map(Line::cart).toList(),
                        members.addresses(member.getId()),
                        options,
                        rules,
                        balance,
                        amount,
                        member.getId()));
    }

    @Transactional(readOnly = true)
    public Confirmation confirm(long member, CheckoutRequest request) {
        return quote(members.member(member, false), request, false).confirmation;
    }

    @Transactional
    public OmsOrder place(long memberId, CheckoutRequest request) {
        if (request.cartIds() == null || request.cartIds().isEmpty())
            throw new ApiException("请选择要购买的商品");
        if (request.requestKey() != null && !request.requestKey().matches("[A-Za-z0-9_-]{1,64}"))
            throw new ApiException("下单请求编号无效");
        var member = members.member(memberId, true);
        if (request.requestKey() != null) {
            var existing =
                    jdbc.queryForList(
                            "SELECT order_id FROM oms_checkout WHERE member_id=? AND request_key=?"
                                + " FOR UPDATE",
                            Long.class,
                            memberId,
                            request.requestKey());
            if (!existing.isEmpty()) return orders.selectById(existing.get(0));
        }
        var quote = quote(member, request, true);
        var summary = quote.confirmation;
        var address =
                summary.memberReceiveAddressList.stream()
                        .filter(a -> a.getId().equals(request.memberReceiveAddressId()))
                        .findFirst()
                        .orElseThrow(() -> new ApiException("请选择当前会员的收货地址"));
        var amount = summary.calcAmount;
        if (request.expectedPayAmount() != null
                && amount.payAmount.compareTo(request.expectedPayAmount()) != 0)
            throw new ApiException("结算金额已变更，请刷新后确认");
        var order = new OmsOrder();
        order.setOrderSn(UUID.randomUUID().toString().replace("-", ""));
        order.setMemberId(memberId);
        order.setMemberUsername(member.getUsername());
        order.setStatus(0);
        order.setPayType(0);
        order.setOrderType(quote.lines.stream().anyMatch(l -> l.sale != null) ? 1 : 0);
        order.setDeleteStatus(0);
        order.setConfirmStatus(0);
        order.setCreateTime(LocalDateTime.now());
        order.setReceiverName(address.getName());
        order.setReceiverPhone(address.getPhoneNumber());
        order.setReceiverPostCode(address.getPostCode());
        order.setReceiverProvince(address.getProvince());
        order.setReceiverCity(address.getCity());
        order.setReceiverRegion(address.getRegion());
        order.setReceiverDetailAddress(address.getDetailAddress());
        order.setTotalAmount(amount.totalAmount);
        order.setPayAmount(amount.payAmount);
        order.setFreightAmount(amount.freightAmount);
        order.setPromotionAmount(amount.promotionAmount);
        order.setCouponAmount(amount.couponAmount);
        order.setIntegrationAmount(amount.integrationAmount);
        order.setDiscountAmount(ZERO);
        order.setUseIntegration(request.useIntegration() == null ? 0 : request.useIntegration());
        if (quote.selected != null) order.setCouponId(quote.selected.couponId());
        order.setNote(request.note());
        orders.insert(order);
        jdbc.update(
                "INSERT INTO oms_checkout(order_id,member_id,request_key) VALUES(?,?,?)",
                order.getId(),
                memberId,
                request.requestKey());
        var couponShares =
                split(
                        quote.lines,
                        amount.couponAmount,
                        l -> quote.selected == null ? ZERO : eligible(l, quote.selected));
        var pointShares =
                split(
                        quote.lines,
                        amount.integrationAmount,
                        l -> l.subtotal.subtract(couponShares.get(l.cart.getId())));
        for (var l : quote.lines) {
            var item = l.item;
            item.setOrderId(order.getId());
            item.setOrderSn(order.getOrderSn());
            item.setCouponAmount(couponShares.get(l.cart.getId()));
            item.setIntegrationAmount(pointShares.get(l.cart.getId()));
            item.setRealAmount(
                    l.subtotal
                            .subtract(item.getCouponAmount())
                            .subtract(item.getIntegrationAmount()));
            inventory.reserve(
                    item.getProductId(), item.getProductSkuId(), item.getProductQuantity());
            if (l.sale != null)
                flash.reserve(l.sale, order.getId(), memberId, item.getProductQuantity());
            items.insert(item);
        }
        if (quote.selected != null)
            coupons.use(quote.selected, memberId, order.getId(), order.getOrderSn());
        members.adjustPoints(memberId, -order.getUseIntegration());
        if (cartService.delete(memberId, request.cartIds()) != quote.lines.size())
            throw new ApiException("购物车已变更");
        return order;
    }

    // 按行金额分摊，最后一行承担余下的分，确保明细和订单合计一致。
    private static Map<Long, BigDecimal> split(
            List<Line> lines, BigDecimal discount, Function<Line, BigDecimal> weight) {
        var result = new HashMap<Long, BigDecimal>();
        var base = lines.stream().map(weight).reduce(ZERO, BigDecimal::add);
        var remaining = discount;
        for (var line : lines) {
            var value = weight.apply(line);
            var share =
                    value.signum() == 0
                            ? ZERO
                            : remaining.multiply(value).divide(base, 2, RoundingMode.DOWN);
            result.put(line.cart.getId(), share);
            remaining = remaining.subtract(share);
            base = base.subtract(value);
        }
        return result;
    }

    /** 由已锁定订单的状态转换调用，旧订单没有本版本的预留记录。 */
    public void finish(OmsOrder order, boolean paid) {
        if (jdbc.queryForList(
                        "SELECT order_id FROM oms_checkout WHERE order_id=?",
                        Long.class,
                        order.getId())
                .isEmpty()) return;
        var rows =
                items.selectList(
                        new LambdaQueryWrapper<OmsOrderItem>()
                                .eq(OmsOrderItem::getOrderId, order.getId())
                                .orderByAsc(
                                        OmsOrderItem::getProductId, OmsOrderItem::getProductSkuId));
        for (var item : rows)
            inventory.finish(
                    item.getProductId(), item.getProductSkuId(), item.getProductQuantity(), paid);
        if (!paid) {
            flash.release(order.getId());
            coupons.release(order.getId(), order.getCouponId());
            if (order.getUseIntegration() != null)
                members.adjustPoints(order.getMemberId(), order.getUseIntegration());
        }
    }
}
