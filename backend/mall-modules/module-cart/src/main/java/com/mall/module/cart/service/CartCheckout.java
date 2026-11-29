package com.mall.module.cart.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mall.common.exception.ApiException;
import com.mall.module.cart.entity.OmsCartItem;
import com.mall.module.cart.mapper.OmsCartItemMapper;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CartCheckout {
    private final OmsCartItemMapper mapper;

    public List<OmsCartItem> selected(long member, List<Long> ids, boolean lock) {
        if (ids != null
                && (ids.stream().anyMatch(id -> id == null || id <= 0)
                        || new HashSet<>(ids).size() != ids.size()))
            throw new ApiException("购物车选择无效");
        var query =
                new LambdaQueryWrapper<OmsCartItem>()
                        .eq(OmsCartItem::getMemberId, member)
                        .eq(OmsCartItem::getDeleteStatus, 0);
        if (ids != null && !ids.isEmpty()) query.in(OmsCartItem::getId, ids);
        query.orderByAsc(
                OmsCartItem::getProductId, OmsCartItem::getProductSkuId, OmsCartItem::getId);
        if (lock) query.last("FOR UPDATE");
        var rows = mapper.selectList(query);
        if (ids != null && !ids.isEmpty() && rows.size() != ids.size())
            throw new ApiException("所选购物车商品已变更");
        return rows;
    }
}
