package com.mall.module.marketing.service;

import com.mall.common.exception.ApiException;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CheckoutCoupons {
    private final JdbcTemplate jdbc;

    public record Offer(
            long historyId,
            long couponId,
            String couponName,
            BigDecimal couponAmount,
            BigDecimal minPoint,
            int useType,
            List<Long> scope) {
        public boolean matches(Long product, Long category) {
            return useType == 0
                    || (useType == 1 && category != null && scope.contains(category))
                    || (useType == 2 && scope.contains(product));
        }
    }

    public List<Offer> owned(long member) {
        var offers =
                jdbc.query(
                        """
SELECT h.id,c.id,c.name,c.amount,COALESCE(c.min_point,0),COALESCE(c.use_type,0)
FROM sms_coupon_history h JOIN sms_coupon c ON c.id=h.coupon_id
WHERE h.member_id=? AND h.use_status=0 AND c.amount>0
  AND (c.start_time IS NULL OR c.start_time<=CURRENT_TIMESTAMP)
  AND (c.end_time IS NULL OR c.end_time>=CURRENT_TIMESTAMP)
ORDER BY c.amount DESC,h.id
""",
                        (r, i) ->
                                new Offer(
                                        r.getLong(1),
                                        r.getLong(2),
                                        r.getString(3),
                                        r.getBigDecimal(4),
                                        r.getBigDecimal(5),
                                        r.getInt(6),
                                        List.of()),
                        member);
        var categoryScopes =
                loadScopes(
                        offers,
                        1,
                        "SELECT coupon_id,product_category_id FROM"
                            + " sms_coupon_product_category_relation WHERE coupon_id IN (:ids)");
        var productScopes =
                loadScopes(
                        offers,
                        2,
                        "SELECT coupon_id,product_id FROM sms_coupon_product_relation WHERE"
                            + " coupon_id IN (:ids)");
        return offers.stream()
                .map(
                        o ->
                                new Offer(
                                        o.historyId(),
                                        o.couponId(),
                                        o.couponName(),
                                        o.couponAmount(),
                                        o.minPoint(),
                                        o.useType(),
                                        (o.useType() == 1 ? categoryScopes : productScopes)
                                                .getOrDefault(o.couponId(), List.of())))
                .toList();
    }

    private Map<Long, List<Long>> loadScopes(List<Offer> offers, int type, String sql) {
        var ids =
                offers.stream()
                        .filter(o -> o.useType() == type)
                        .map(Offer::couponId)
                        .distinct()
                        .toList();
        Map<Long, List<Long>> result = new HashMap<>();
        if (!ids.isEmpty()) {
            new NamedParameterJdbcTemplate(jdbc)
                    .query(
                            sql,
                            Map.of("ids", ids),
                            (RowCallbackHandler)
                                    row ->
                                            result.computeIfAbsent(
                                                            row.getLong(1), k -> new ArrayList<>())
                                                    .add(row.getLong(2)));
        }
        return result;
    }

    public record Available(
            long id, String couponName, BigDecimal couponAmount, BigDecimal couponMinPoint) {}

    public List<Available> forProduct(long product, Long category) {
        return jdbc.query(
                """
SELECT c.id,c.name,c.amount,COALESCE(c.min_point,0) FROM sms_coupon c
WHERE c.count>0 AND c.amount>0 AND (c.enable_time IS NULL OR c.enable_time<=CURRENT_TIMESTAMP)
  AND (c.end_time IS NULL OR c.end_time>=CURRENT_TIMESTAMP)
  AND (c.use_type=0 OR (c.use_type=1 AND EXISTS (SELECT 1 FROM sms_coupon_product_category_relation r WHERE r.coupon_id=c.id AND r.product_category_id=?))
  OR (c.use_type=2 AND EXISTS (SELECT 1 FROM sms_coupon_product_relation r WHERE r.coupon_id=c.id AND r.product_id=?)))
ORDER BY c.amount DESC,c.id
""",
                (r, i) ->
                        new Available(
                                r.getLong(1),
                                r.getString(2),
                                r.getBigDecimal(3),
                                r.getBigDecimal(4)),
                category,
                product);
    }

    public record WalletItem(
            long id,
            long couponId,
            String couponName,
            BigDecimal couponAmount,
            BigDecimal couponMinPoint,
            String couponCode,
            Timestamp createTime,
            Timestamp useTime) {}

    public List<WalletItem> wallet(long member, int status) {
        return jdbc.query(
                """
SELECT h.id,c.id,c.name,c.amount,COALESCE(c.min_point,0),h.coupon_code,h.create_time,h.use_time
FROM sms_coupon_history h JOIN sms_coupon c ON c.id=h.coupon_id
WHERE h.member_id=? AND CASE WHEN h.use_status=0 AND c.end_time<CURRENT_TIMESTAMP THEN 2 ELSE h.use_status END=?
ORDER BY h.id DESC
""",
                (r, i) ->
                        new WalletItem(
                                r.getLong(1),
                                r.getLong(2),
                                r.getString(3),
                                r.getBigDecimal(4),
                                r.getBigDecimal(5),
                                r.getString(6),
                                r.getTimestamp(7),
                                r.getTimestamp(8)),
                member,
                status);
    }

    public void use(Offer offer, long member, long order, String sn) {
        int count =
                jdbc.update(
                        "UPDATE sms_coupon_history SET"
                            + " use_status=1,use_time=CURRENT_TIMESTAMP,order_id=?,order_sn=? WHERE"
                            + " id=? AND member_id=? AND use_status=0",
                        order,
                        sn,
                        offer.historyId(),
                        member);
        if (count != 1) throw new ApiException("优惠券状态已变更");
        jdbc.update(
                "UPDATE sms_coupon SET use_count=COALESCE(use_count,0)+1 WHERE id=?",
                offer.couponId());
    }

    public void release(long order, Long coupon) {
        if (coupon == null) return;
        int n =
                jdbc.update(
                        "UPDATE sms_coupon_history SET"
                            + " use_status=0,use_time=NULL,order_id=NULL,order_sn=NULL WHERE"
                            + " order_id=? AND coupon_id=? AND use_status=1",
                        order,
                        coupon);
        if (n > 0)
            jdbc.update(
                    "UPDATE sms_coupon SET use_count=GREATEST(COALESCE(use_count,0)-?,0) WHERE"
                        + " id=?",
                    n,
                    coupon);
    }
}
