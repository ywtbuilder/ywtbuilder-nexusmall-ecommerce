package com.mall.module.marketing.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mall.common.exception.ApiException;
import com.mall.module.marketing.entity.SmsCoupon;
import com.mall.module.marketing.entity.SmsCouponHistory;
import com.mall.module.marketing.mapper.SmsCouponHistoryMapper;
import com.mall.module.marketing.mapper.SmsCouponMapper;
import com.mall.module.marketing.service.CouponService;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CouponServiceImpl implements CouponService {

    private final JdbcTemplate jdbc;
    private final SmsCouponMapper couponMapper;
    private final SmsCouponHistoryMapper couponHistoryMapper;

    public CouponServiceImpl(
            SmsCouponMapper couponMapper,
            SmsCouponHistoryMapper couponHistoryMapper,
            JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.couponMapper = couponMapper;
        this.couponHistoryMapper = couponHistoryMapper;
    }

    @Override
    public Page<SmsCoupon> list(
            String name, Integer type, Integer useType, Integer pageNum, Integer pageSize) {
        Page<SmsCoupon> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<SmsCoupon> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(name)) {
            wrapper.like(SmsCoupon::getName, name);
        }
        if (type != null) {
            wrapper.eq(SmsCoupon::getType, type);
        }
        if (useType != null) wrapper.eq(SmsCoupon::getUseType, useType);
        return couponMapper.selectPage(page, wrapper);
    }

    @Override
    @Transactional
    public int create(SmsCoupon coupon) {
        coupon.setId(null);
        coupon.setUseCount(0);
        coupon.setReceiveCount(0);
        if (coupon.getUseType() == null) coupon.setUseType(0);
        int count = couponMapper.insert(coupon);
        saveScope(coupon);
        return count;
    }

    @Override
    @Transactional
    public int update(Long id, SmsCoupon coupon) {
        var prior =
                couponMapper.selectOne(
                        new LambdaQueryWrapper<SmsCoupon>()
                                .eq(SmsCoupon::getId, id)
                                .last("FOR UPDATE"));
        if (prior == null) throw new ApiException("找不到优惠券");
        coupon.setId(id);
        coupon.setUseCount(null);
        coupon.setReceiveCount(null);
        if (coupon.getUseType() == null) coupon.setUseType(prior.getUseType());
        int count = couponMapper.updateById(coupon);
        saveScope(coupon);
        return count;
    }

    @Override
    public int delete(Long id) {
        return couponMapper.deleteById(id);
    }

    @Override
    public SmsCoupon getItem(Long id) {
        var coupon = couponMapper.selectById(id);
        if (coupon != null) {
            coupon.setProductIds(
                    jdbc.queryForList(
                            "SELECT product_id FROM sms_coupon_product_relation WHERE coupon_id=?",
                            Long.class,
                            id));
            coupon.setCategoryIds(
                    jdbc.queryForList(
                            "SELECT product_category_id FROM sms_coupon_product_category_relation"
                                + " WHERE coupon_id=?",
                            Long.class,
                            id));
        }
        return coupon;
    }

    private void saveScope(SmsCoupon coupon) {
        long id = coupon.getId();
        if (coupon.getProductIds() != null) {
            jdbc.update("DELETE FROM sms_coupon_product_relation WHERE coupon_id=?", id);
            for (long product : new LinkedHashSet<>(coupon.getProductIds())) {
                if (jdbc.update(
                                "INSERT INTO"
                                    + " sms_coupon_product_relation(coupon_id,product_id,product_name,product_sn)"
                                    + " SELECT ?,id,name,product_sn FROM pms_product WHERE id=? AND"
                                    + " delete_status=0",
                                id,
                                product)
                        != 1) throw new ApiException("所选商品不存在");
            }
        }
        if (coupon.getCategoryIds() != null) {
            jdbc.update("DELETE FROM sms_coupon_product_category_relation WHERE coupon_id=?", id);
            for (long category : new LinkedHashSet<>(coupon.getCategoryIds())) {
                if (jdbc.update(
                                "INSERT INTO"
                                    + " sms_coupon_product_category_relation(coupon_id,product_category_id,product_category_name)"
                                    + " SELECT ?,id,name FROM pms_product_category WHERE id=?",
                                id,
                                category)
                        != 1) throw new ApiException("所选分类不存在");
            }
        }
        if (Integer.valueOf(1).equals(coupon.getUseType())
                        && jdbc.queryForObject(
                                        "SELECT COUNT(*) FROM sms_coupon_product_category_relation"
                                            + " WHERE coupon_id=?",
                                        Integer.class,
                                        id)
                                == 0
                || Integer.valueOf(2).equals(coupon.getUseType())
                        && jdbc.queryForObject(
                                        "SELECT COUNT(*) FROM sms_coupon_product_relation WHERE"
                                            + " coupon_id=?",
                                        Integer.class,
                                        id)
                                == 0) throw new ApiException("请选择优惠券适用的商品或分类");
    }

    @Override
    @Transactional
    public int receive(Long couponId, Long memberId, String memberNickname, Long memberLevelId) {
        SmsCoupon coupon =
                couponMapper.selectOne(
                        new LambdaQueryWrapper<SmsCoupon>()
                                .eq(SmsCoupon::getId, couponId)
                                .last("FOR UPDATE"));
        var now = LocalDateTime.now();
        if (coupon == null
                || coupon.getCount() == null
                || coupon.getCount() <= 0
                || coupon.getEnableTime() != null && coupon.getEnableTime().isAfter(now)
                || coupon.getEndTime() != null && coupon.getEndTime().isBefore(now)
                || coupon.getMemberLevel() != null
                        && coupon.getMemberLevel() > 0
                        && !Long.valueOf(coupon.getMemberLevel()).equals(memberLevelId)) {
            return 0;
        }
        // 判断是否超过限领数量
        long receivedCount = couponHistoryMapper.selectCount(
                new LambdaQueryWrapper<SmsCouponHistory>()
                        .eq(SmsCouponHistory::getCouponId, couponId)
                        .eq(SmsCouponHistory::getMemberId, memberId));
        if (coupon.getPerLimit() != null
                && coupon.getPerLimit() > 0
                && receivedCount >= coupon.getPerLimit()) {
            return 0;
        }
        // 领取
        SmsCouponHistory history = new SmsCouponHistory();
        history.setCouponId(couponId);
        history.setMemberId(memberId);
        history.setMemberNickname(memberNickname);
        history.setCouponCode(UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        history.setGetType(1);
        history.setCreateTime(LocalDateTime.now());
        history.setUseStatus(0);
        couponHistoryMapper.insert(history);
        // 乐观扣减：防止高并发超领（UPDATE WHERE count > 0）
        int updated =
                couponMapper.update(
                        null,
                        new LambdaUpdateWrapper<SmsCoupon>()
                                .eq(SmsCoupon::getId, couponId)
                                .gt(SmsCoupon::getCount, 0)
                                .setSql("count = count - 1")
                                .setSql("receive_count = IFNULL(receive_count, 0) + 1"));
        if (updated == 0) {
            // 扣减失败，回滚领取记录
            throw new RuntimeException("优惠券已被领完");
        }
        return 1;
    }

    @Override
    public List<SmsCoupon> listByMember(Long memberId, Integer useStatus) {
        LambdaQueryWrapper<SmsCouponHistory> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SmsCouponHistory::getMemberId, memberId);
        if (useStatus != null) {
            wrapper.eq(SmsCouponHistory::getUseStatus, useStatus);
        }
        List<SmsCouponHistory> histories = couponHistoryMapper.selectList(wrapper);
        List<Long> couponIds = histories.stream()
                .map(SmsCouponHistory::getCouponId)
                .distinct()
                .collect(Collectors.toList());
        if (couponIds.isEmpty()) return List.of();
        return couponMapper.selectByIds(couponIds);
    }
}
