package com.mall.module.product.service;

import com.mall.module.product.entity.PmsProduct;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CatalogPromotions {
    private final JdbcTemplate jdbc;

    public record Entry(long id, BigDecimal unit, BigDecimal skuPromotion, int quantity) {
        BigDecimal gross() {
            return unit.multiply(BigDecimal.valueOf(quantity));
        }
    }

    /** 同商品的不同规格合并判断阶梯和满减门槛，返回每行折后小计。 */
    public Map<Long, BigDecimal> subtotals(PmsProduct product, Long level, List<Entry> rows) {
        var amounts = new HashMap<Long, BigDecimal>();
        int type = Objects.requireNonNullElse(product.getPromotionType(), 0);
        if (type == 0 || type == 5) return amounts;
        var total = rows.stream().map(Entry::gross).reduce(BigDecimal.ZERO, BigDecimal::add);
        int quantity = rows.stream().mapToInt(Entry::quantity).sum();
        var now = LocalDateTime.now();
        switch (type) {
            case 1 -> {
                if (product.getPromotionStartTime() != null
                                && now.isBefore(product.getPromotionStartTime())
                        || product.getPromotionEndTime() != null
                                && now.isAfter(product.getPromotionEndTime())) break;
                for (var row : rows) {
                    var promo =
                            row.skuPromotion() != null
                                    ? row.skuPromotion()
                                    : product.getPromotionPrice();
                    if (promo != null && promo.signum() >= 0)
                        amounts.put(
                                row.id(),
                                row.unit().min(promo).multiply(BigDecimal.valueOf(row.quantity())));
                }
            }
            case 2 -> {
                if (level == null) break;
                var price =
                        jdbc.queryForList(
                                "SELECT member_price FROM pms_member_price WHERE product_id=? AND"
                                    + " member_level_id=? AND member_price>=0 ORDER BY member_price"
                                    + " LIMIT 1",
                                BigDecimal.class,
                                product.getId(),
                                level);
                if (!price.isEmpty())
                    for (var row : rows)
                        amounts.put(
                                row.id(),
                                row.unit()
                                        .min(price.get(0))
                                        .multiply(BigDecimal.valueOf(row.quantity())));
            }
            case 3 -> {
                var rate =
                        jdbc.queryForList(
                                "SELECT discount FROM pms_product_ladder WHERE product_id=? AND"
                                    + " count<=? AND discount BETWEEN 0 AND 1 ORDER BY count"
                                    + " DESC,discount LIMIT 1",
                                BigDecimal.class,
                                product.getId(),
                                quantity);
                if (!rate.isEmpty())
                    for (var row : rows)
                        amounts.put(
                                row.id(),
                                row.gross()
                                        .multiply(rate.get(0))
                                        .setScale(2, RoundingMode.HALF_UP));
            }
            case 4 -> {
                var offer =
                        jdbc.queryForList(
                                "SELECT reduce_price FROM pms_product_full_reduction WHERE"
                                    + " product_id=? AND full_price<=? AND reduce_price>0 ORDER BY"
                                    + " full_price DESC,reduce_price DESC LIMIT 1",
                                BigDecimal.class,
                                product.getId(),
                                total);
                if (offer.isEmpty() || total.signum() == 0) break;
                var discount = offer.get(0).min(total);
                for (var row : rows) {
                    var gross = row.gross();
                    if (gross.signum() == 0) continue;
                    var share = discount.multiply(gross).divide(total, 2, RoundingMode.DOWN);
                    amounts.put(row.id(), gross.subtract(share));
                    discount = discount.subtract(share);
                    total = total.subtract(gross);
                }
            }
            default -> {}
        }
        return amounts;
    }
}
