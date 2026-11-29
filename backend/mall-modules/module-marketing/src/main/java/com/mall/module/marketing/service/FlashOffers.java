package com.mall.module.marketing.service;

import com.mall.common.exception.ApiException;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;

@Service
@RequiredArgsConstructor
public class FlashOffers {
    private static final ZoneId CAMPAIGN_ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate jdbc;

    public record Offer(
            long id,
            long productId,
            BigDecimal price,
            int limitPerMember,
            long sessionId,
            String sessionName,
            String startTime,
            String endTime,
            String campaign) {}

    private static final String ACTIVE =
            """
SELECT r.id,r.product_id,r.flash_promotion_price,COALESCE(r.flash_promotion_limit,0),s.id,s.name,s.start_time,s.end_time,f.title
FROM sms_flash_promotion_product_relation r
JOIN sms_flash_promotion f ON f.id=r.flash_promotion_id
JOIN sms_flash_promotion_session s ON s.id=r.flash_promotion_session_id
WHERE f.status=1 AND s.status=1 AND :today BETWEEN f.start_date AND f.end_date
  AND :now>=s.start_time AND :now<s.end_time
  AND r.flash_promotion_count>0 AND r.flash_promotion_price>=0
""";

    private static final RowMapper<Offer> MAP =
            (r, i) ->
                    new Offer(
                            r.getLong(1),
                            r.getLong(2),
                            r.getBigDecimal(3),
                            r.getInt(4),
                            r.getLong(5),
                            r.getString(6),
                            r.getString(7),
                            r.getString(8),
                            r.getString(9));

    private MapSqlParameterSource sessionTime() {
        var time = LocalDateTime.now(CAMPAIGN_ZONE);
        return new MapSqlParameterSource("today", time.toLocalDate())
                .addValue("now", time.toLocalTime());
    }

    public List<Offer> active() {
        return new NamedParameterJdbcTemplate(jdbc)
                .query(ACTIVE + " ORDER BY r.sort DESC,r.id LIMIT 100", sessionTime(), MAP);
    }

    public List<Offer> forProducts(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return new NamedParameterJdbcTemplate(jdbc)
                .query(
                        ACTIVE + " AND r.product_id IN (:ids) ORDER BY r.sort DESC,r.id",
                        sessionTime().addValue("ids", ids),
                        MAP);
    }

    public void reserve(Offer offer, long order, long member, int qty) {
        var time = LocalDateTime.now(CAMPAIGN_ZONE);
        int count =
                jdbc.update(
                        """
UPDATE sms_flash_promotion_product_relation SET flash_promotion_count=flash_promotion_count-?
WHERE id=? AND flash_promotion_count>=? AND flash_promotion_price=? AND COALESCE(flash_promotion_limit,0)=?
AND EXISTS (SELECT 1 FROM sms_flash_promotion f WHERE f.id=flash_promotion_id AND f.status=1
    AND ? BETWEEN f.start_date AND f.end_date)
AND EXISTS (SELECT 1 FROM sms_flash_promotion_session s WHERE s.id=flash_promotion_session_id AND s.status=1
    AND ?>=s.start_time AND ?<s.end_time)
""",
                        qty,
                        offer.id(),
                        qty,
                        offer.price(),
                        offer.limitPerMember(),
                        time.toLocalDate(),
                        time.toLocalTime(),
                        time.toLocalTime());
        if (count != 1) throw new ApiException("秒杀库存不足");
        var purchased =
                jdbc
                        .query(
                                "SELECT quantity FROM sms_flash_allocation WHERE member_id=? AND"
                                        + " relation_id=? FOR UPDATE",
                                (r, i) -> r.getInt(1),
                                member,
                                offer.id())
                        .stream()
                        .mapToInt(Integer::intValue)
                        .sum();
        if (offer.limitPerMember() > 0 && purchased + qty > offer.limitPerMember())
            throw new ApiException("超过秒杀限购数量");
        jdbc.update(
                "INSERT INTO sms_flash_allocation(order_id,relation_id,member_id,quantity)"
                        + " VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE quantity=quantity+?",
                order,
                offer.id(),
                member,
                qty,
                qty);
    }

    public void release(long order) {
        var rows =
                jdbc.query(
                        "SELECT relation_id,quantity FROM sms_flash_allocation WHERE order_id=?"
                                + " ORDER BY relation_id FOR UPDATE",
                        (r, i) -> new long[] {r.getLong(1), r.getInt(2)},
                        order);
        for (var row : rows)
            jdbc.update(
                    "UPDATE sms_flash_promotion_product_relation SET"
                            + " flash_promotion_count=flash_promotion_count+? WHERE id=?",
                    row[1],
                    row[0]);
        jdbc.update("DELETE FROM sms_flash_allocation WHERE order_id=?", order);
    }
}
