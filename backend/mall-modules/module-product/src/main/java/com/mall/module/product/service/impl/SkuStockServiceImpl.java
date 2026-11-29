package com.mall.module.product.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mall.common.exception.ApiException;
import com.mall.module.product.entity.PmsProduct;
import com.mall.module.product.entity.PmsSkuStock;
import com.mall.module.product.mapper.PmsProductMapper;
import com.mall.module.product.mapper.PmsSkuStockMapper;
import com.mall.module.product.service.SkuStockService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class SkuStockServiceImpl implements SkuStockService {

    private final PmsProductMapper products;
    private final PmsSkuStockMapper skuStockMapper;

    public SkuStockServiceImpl(PmsSkuStockMapper skuStockMapper, PmsProductMapper products) {
        this.products = products;
        this.skuStockMapper = skuStockMapper;
    }

    @Override
    public List<PmsSkuStock> getList(Long pid, String keyword) {
        LambdaQueryWrapper<PmsSkuStock> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PmsSkuStock::getProductId, pid);
        if (StringUtils.hasText(keyword)) {
            wrapper.like(PmsSkuStock::getSkuCode, keyword);
        }
        return skuStockMapper.selectList(wrapper);
    }

    @Override
    @Transactional
    public int update(Long pid, List<PmsSkuStock> skuStockList) {
        if (skuStockList == null) return 0;
        var parent =
                products.selectOne(
                        new LambdaQueryWrapper<PmsProduct>()
                                .select(PmsProduct::getId)
                                .eq(PmsProduct::getId, pid)
                                .last("FOR UPDATE"));
        if (parent == null) throw new ApiException("商品不存在");
        var original =
                skuStockMapper.selectList(
                        new LambdaQueryWrapper<PmsSkuStock>()
                                .eq(PmsSkuStock::getProductId, pid)
                                .orderByAsc(PmsSkuStock::getId)
                                .last("FOR UPDATE"));
        var remaining = original.stream().collect(Collectors.toMap(PmsSkuStock::getId, s -> s));
        for (var row : skuStockList) {
            row.setProductId(pid);
            row.setLockStock(null);
            row.setSale(null);
            if (row.getId() == null) {
                if (row.getPrice() == null
                        || row.getPrice().signum() < 0
                        || row.getStock() == null
                        || row.getStock() < 0) throw new ApiException("新规格需要有效的价格和库存");
                if (!StringUtils.hasText(row.getSkuCode()))
                    row.setSkuCode(pid + "_" + UUID.randomUUID().toString().substring(0, 12));
                skuStockMapper.insert(row);
            } else {
                var old = remaining.remove(row.getId());
                if (old == null) throw new ApiException("商品规格已被更改，请刷新");
                if (row.getPrice() != null && row.getPrice().signum() < 0
                        || row.getStock() != null
                                && row.getStock()
                                        < (old.getLockStock() == null ? 0 : old.getLockStock()))
                    throw new ApiException("库存不能低于预留数量，价格不能为负");
                skuStockMapper.updateById(row);
            }
        }
        for (var unused : remaining.values()) {
            if (unused.getLockStock() != null && unused.getLockStock() > 0)
                throw new ApiException("规格存在待付款订单，无法删除");
            skuStockMapper.deleteById(unused.getId());
        }
        return skuStockList.size();
    }
}
