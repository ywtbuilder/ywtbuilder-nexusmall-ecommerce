package com.mall.module.marketing.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mall.common.exception.ApiException;
import com.mall.module.marketing.entity.SmsFlashPromotionProductRelation;
import com.mall.module.marketing.mapper.SmsFlashPromotionProductRelationMapper;
import com.mall.module.marketing.service.FlashPromotionProductRelationService;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class FlashPromotionProductRelationServiceImpl implements FlashPromotionProductRelationService {

    private final JdbcTemplate jdbc;
    private final SmsFlashPromotionProductRelationMapper relationMapper;

    public FlashPromotionProductRelationServiceImpl(
            SmsFlashPromotionProductRelationMapper relationMapper, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.relationMapper = relationMapper;
    }

    @Override
    @Transactional
    public int create(List<SmsFlashPromotionProductRelation> list) {
        int count = 0;
        for (SmsFlashPromotionProductRelation relation : list) {
            if (relation.getProductId() == null
                    || relation.getFlashPromotionPrice() == null
                    || relation.getFlashPromotionCount() == null)
                throw new ApiException("须指定商品、价格和数量");
            var campaign =
                    jdbc.queryForList(
                            "SELECT id FROM sms_flash_promotion WHERE id=? FOR UPDATE",
                            Long.class,
                            relation.getFlashPromotionId());
            if (campaign.isEmpty()
                    || jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM sms_flash_promotion_session WHERE id=?",
                                    Integer.class,
                                    relation.getFlashPromotionSessionId())
                            == 0
                    || jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM pms_product WHERE id=? AND"
                                        + " delete_status=0",
                                    Integer.class,
                                    relation.getProductId())
                            == 0) throw new ApiException("找不到活动、场次或商品");
            if (jdbc.queryForObject(
                            "SELECT COUNT(*) FROM sms_flash_promotion_product_relation WHERE"
                                + " flash_promotion_id=? AND flash_promotion_session_id=? AND"
                                + " product_id=?",
                            Integer.class,
                            relation.getFlashPromotionId(),
                            relation.getFlashPromotionSessionId(),
                            relation.getProductId())
                    > 0) throw new ApiException("此商品已在本场次中");
            validate(relation);
            relation.setId(null);
            relationMapper.insert(relation);
            count++;
        }
        return count;
    }

    @Override
    public int update(Long id, SmsFlashPromotionProductRelation relation) {
        validate(relation);
        relation.setId(id);
        relation.setProductId(null);
        relation.setFlashPromotionId(null);
        relation.setFlashPromotionSessionId(null);
        if (relation.getFlashPromotionCount() == null
                && relation.getFlashPromotionLimit() == null
                && relation.getFlashPromotionPrice() == null
                && relation.getSort() == null) return 0;
        return relationMapper.updateById(relation);
    }

    private void validate(SmsFlashPromotionProductRelation r) {
        if (r.getFlashPromotionPrice() != null && r.getFlashPromotionPrice().signum() < 0
                || r.getFlashPromotionCount() != null && r.getFlashPromotionCount() < 0
                || r.getFlashPromotionLimit() != null && r.getFlashPromotionLimit() < 0)
            throw new ApiException("秒杀价格、数量和限购须大于等于零");
    }

    @Override
    @Transactional
    public int delete(Long id) {
        var relation =
                jdbc.queryForList(
                        "SELECT id FROM sms_flash_promotion_product_relation WHERE id=? FOR UPDATE",
                        Long.class,
                        id);
        if (relation.isEmpty()) return 0;
        if (!jdbc.queryForList(
                        "SELECT a.order_id FROM sms_flash_allocation a JOIN oms_order o ON"
                            + " o.id=a.order_id WHERE a.relation_id=? AND o.status=0 LIMIT 1",
                        Long.class,
                        id)
                .isEmpty()) throw new ApiException("本场次商品仍有待支付订单");
        return relationMapper.deleteById(id);
    }

    @Override
    public SmsFlashPromotionProductRelation getItem(Long id) {
        return relationMapper.selectById(id);
    }

    @Override
    public Page<SmsFlashPromotionProductRelation> list(Long flashPromotionId, Long flashPromotionSessionId,
                                                        Integer pageNum, Integer pageSize) {
        Page<SmsFlashPromotionProductRelation> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<SmsFlashPromotionProductRelation> wrapper = new LambdaQueryWrapper<>();
        if (flashPromotionId != null) {
            wrapper.eq(SmsFlashPromotionProductRelation::getFlashPromotionId, flashPromotionId);
        }
        if (flashPromotionSessionId != null) {
            wrapper.eq(SmsFlashPromotionProductRelation::getFlashPromotionSessionId, flashPromotionSessionId);
        }
        return relationMapper.selectPage(page, wrapper);
    }
}
