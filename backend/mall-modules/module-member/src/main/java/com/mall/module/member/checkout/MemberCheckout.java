package com.mall.module.member.checkout;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mall.common.exception.ApiException;
import com.mall.module.member.entity.UmsMember;
import com.mall.module.member.entity.UmsMemberReceiveAddress;
import com.mall.module.member.mapper.UmsMemberMapper;
import com.mall.module.member.mapper.UmsMemberReceiveAddressMapper;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MemberCheckout {
    private final UmsMemberMapper members;
    private final UmsMemberReceiveAddressMapper addresses;
    private final JdbcTemplate jdbc;

    public UmsMember member(long id, boolean lock) {
        var query = new LambdaQueryWrapper<UmsMember>().eq(UmsMember::getId, id);
        if (lock) query.last("FOR UPDATE");
        var member = members.selectOne(query);
        if (member == null) throw new ApiException("会员不存在");
        return member;
    }

    public List<UmsMemberReceiveAddress> addresses(long member) {
        return addresses.selectList(
                new LambdaQueryWrapper<UmsMemberReceiveAddress>()
                        .eq(UmsMemberReceiveAddress::getMemberId, member)
                        .orderByDesc(UmsMemberReceiveAddress::getDefaultStatus));
    }

    public record PointsRule(
            int deductionPerAmount, int maxPercentPerOrder, int useUnit, int couponStatus) {
        public BigDecimal discount(int points, int balance, BigDecimal subtotal, boolean coupon) {
            if (points == 0) return BigDecimal.ZERO;
            if (points < 0
                    || points > balance
                    || deductionPerAmount <= 0
                    || useUnit <= 0
                    || points % useUnit != 0
                    || (coupon && couponStatus == 0)) throw new ApiException("积分不足或不符合抵扣规则");
            var value =
                    BigDecimal.valueOf(points)
                            .divide(BigDecimal.valueOf(deductionPerAmount), 2, RoundingMode.DOWN);
            var cap =
                    subtotal.multiply(BigDecimal.valueOf(Math.min(100, maxPercentPerOrder)))
                            .movePointLeft(2);
            if (value.signum() <= 0 || value.compareTo(cap) > 0)
                throw new ApiException("积分抵扣超过本单限额");
            return value;
        }
    }

    public PointsRule rules() {
        return jdbc
                .query(
                        "SELECT deduction_per_amount,max_percent_per_order,use_unit,coupon_status"
                            + " FROM ums_integration_consume_setting ORDER BY id LIMIT 1",
                        (r, i) ->
                                new PointsRule(r.getInt(1), r.getInt(2), r.getInt(3), r.getInt(4)))
                .stream()
                .findFirst()
                .orElse(new PointsRule(0, 0, 0, 0));
    }

    public void adjustPoints(long member, int delta) {
        if (delta != 0
                && jdbc.update(
                                "UPDATE ums_member SET integration=COALESCE(integration,0)+? WHERE"
                                    + " id=? AND COALESCE(integration,0)+?>=0",
                                delta,
                                member,
                                delta)
                        != 1) throw new ApiException("积分余额已变更");
    }
}
