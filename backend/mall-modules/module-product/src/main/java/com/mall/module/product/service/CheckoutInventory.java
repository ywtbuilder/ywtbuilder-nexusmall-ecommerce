package com.mall.module.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mall.common.exception.ApiException;
import com.mall.module.product.entity.PmsProduct;
import com.mall.module.product.entity.PmsSkuStock;
import com.mall.module.product.mapper.PmsProductMapper;
import com.mall.module.product.mapper.PmsSkuStockMapper;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
@RequiredArgsConstructor
public class CheckoutInventory {
    private final PmsProductMapper products;
    private final PmsSkuStockMapper skus;
    private final JdbcTemplate jdbc;

    public record Item(PmsProduct product, PmsSkuStock sku, BigDecimal price) {}

    public Item item(long productId, Long skuId, int qty, boolean lock) {
        var query =
                new LambdaQueryWrapper<PmsProduct>()
                        .select(
                                PmsProduct::getId,
                                PmsProduct::getName,
                                PmsProduct::getPic,
                                PmsProduct::getProductSn,
                                PmsProduct::getBrandName,
                                PmsProduct::getProductCategoryId,
                                PmsProduct::getPrice,
                                PmsProduct::getStock,
                                PmsProduct::getPromotionType,
                                PmsProduct::getPromotionPrice,
                                PmsProduct::getPromotionStartTime,
                                PmsProduct::getPromotionEndTime)
                        .eq(PmsProduct::getId, productId)
                        .eq(PmsProduct::getPublishStatus, 1)
                        .eq(PmsProduct::getDeleteStatus, 0);
        if (lock) query.last("FOR UPDATE");
        var product = products.selectOne(query);
        if (product == null || qty <= 0) throw new ApiException("商品已下架或数量无效");
        var skuQuery =
                new LambdaQueryWrapper<PmsSkuStock>().eq(PmsSkuStock::getProductId, productId);
        if (skuId != null) skuQuery.eq(PmsSkuStock::getId, skuId);
        if (lock) skuQuery.last("FOR UPDATE");
        var choices = skus.selectList(skuQuery);
        if (skuId == null && !choices.isEmpty() || skuId != null && choices.isEmpty())
            throw new ApiException("请选择有效商品规格");
        var sku = choices.isEmpty() ? null : choices.get(0);
        Integer stock = sku == null ? product.getStock() : sku.getStock();
        int locked = sku == null || sku.getLockStock() == null ? 0 : sku.getLockStock();
        if (stock == null || stock - locked < qty)
            throw new ApiException(product.getName() + " 库存不足");
        var price = sku == null || sku.getPrice() == null ? product.getPrice() : sku.getPrice();
        if (price == null || price.signum() < 0) throw new ApiException("商品价格无效");
        return new Item(product, sku, price);
    }

    public void reserve(long product, Long sku, int qty) {
        int count =
                sku == null
                        ? jdbc.update(
                                "UPDATE pms_product SET stock=stock-? WHERE id=? AND stock>=?",
                                qty,
                                product,
                                qty)
                        : jdbc.update(
                                "UPDATE pms_sku_stock SET lock_stock=COALESCE(lock_stock,0)+? WHERE"
                                    + " id=? AND product_id=? AND stock-COALESCE(lock_stock,0)>=?",
                                qty,
                                sku,
                                product,
                                qty);
        if (count != 1) throw new ApiException("商品库存已变更，请刷新结算页");
    }

    public void finish(long product, Long sku, int qty, boolean paid) {
        int count;
        if (sku == null) {
            if (paid) {
                jdbc.update(
                        "UPDATE pms_product SET sale=COALESCE(sale,0)+? WHERE id=?", qty, product);
                return;
            }
            count = jdbc.update("UPDATE pms_product SET stock=stock+? WHERE id=?", qty, product);
        } else {
            count =
                    jdbc.update(
                            "UPDATE pms_sku_stock SET"
                                + " lock_stock=lock_stock-?,stock=stock-?,sale=COALESCE(sale,0)+?"
                                + " WHERE id=? AND product_id=? AND lock_stock>=? AND stock>=?",
                            qty,
                            paid ? qty : 0,
                            paid ? qty : 0,
                            sku,
                            product,
                            qty,
                            paid ? qty : 0);
            if (paid && count == 1)
                jdbc.update(
                        "UPDATE pms_product SET sale=COALESCE(sale,0)+? WHERE id=?", qty, product);
        }
        if (count != 1) throw new ApiException("订单库存预留不一致");
    }
}
