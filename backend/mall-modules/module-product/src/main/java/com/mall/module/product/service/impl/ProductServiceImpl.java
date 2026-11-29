package com.mall.module.product.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mall.common.exception.ApiException;
import com.mall.module.product.dto.PmsProductParam;
import com.mall.module.product.dto.PmsProductResult;
import com.mall.module.product.entity.*;
import com.mall.module.product.mapper.*;
import com.mall.module.product.service.ProductService;
import com.mall.module.product.service.SkuStockService;

import org.springframework.beans.BeanUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

@Service
public class ProductServiceImpl implements ProductService {

    private static final Set<String> HEAVY_TEXT_COLUMNS = Set.of(
            "description",
            "detail_desc",
            "detail_html",
            "detail_mobile_html",
            "album_pics"
    );

    private final SkuStockService skuService;
    private final JdbcTemplate jdbc;
    private final PmsProductMapper productMapper;
    private final PmsMemberPriceMapper memberPriceMapper;
    private final PmsProductLadderMapper productLadderMapper;
    private final PmsProductFullReductionMapper productFullReductionMapper;
    private final PmsSkuStockMapper skuStockMapper;
    private final PmsProductAttributeValueMapper productAttributeValueMapper;

    public ProductServiceImpl(
            PmsProductMapper productMapper,
            PmsMemberPriceMapper memberPriceMapper,
            PmsProductLadderMapper productLadderMapper,
            PmsProductFullReductionMapper productFullReductionMapper,
            PmsSkuStockMapper skuStockMapper,
            PmsProductAttributeValueMapper productAttributeValueMapper,
            SkuStockService skuService,
            JdbcTemplate jdbc) {
        this.skuService = skuService;
        this.jdbc = jdbc;
        this.productMapper = productMapper;
        this.memberPriceMapper = memberPriceMapper;
        this.productLadderMapper = productLadderMapper;
        this.productFullReductionMapper = productFullReductionMapper;
        this.skuStockMapper = skuStockMapper;
        this.productAttributeValueMapper = productAttributeValueMapper;
    }

    @Override
    public Page<PmsProduct> list(String keyword, Long brandId, Long productCategoryId,
                                 Integer publishStatus, Integer verifyStatus,
                                 Integer pageNum, Integer pageSize) {
        Page<PmsProduct> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<PmsProduct> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PmsProduct::getDeleteStatus, 0);
        if (publishStatus != null) {
            wrapper.eq(PmsProduct::getPublishStatus, publishStatus);
        }
        if (verifyStatus != null) {
            wrapper.eq(PmsProduct::getVerifyStatus, verifyStatus);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(PmsProduct::getName, keyword)
                    .or().like(PmsProduct::getProductSn, keyword));
        }
        if (brandId != null) {
            wrapper.eq(PmsProduct::getBrandId, brandId);
        }
        if (productCategoryId != null) {
            wrapper.eq(PmsProduct::getProductCategoryId, productCategoryId);
        }
        applyListProjection(wrapper);
        return productMapper.selectPage(page, wrapper);
    }

    @Override
    @Transactional
    public int create(PmsProductParam productParam) {
        PmsProduct product = new PmsProduct();
        BeanUtils.copyProperties(productParam, product);
        product.setId(null);
        productMapper.insert(product);
        Long productId = product.getId();
        // 会员价格
        relateAndInsertList(
                memberPriceMapper,
                PmsMemberPrice::setProductId,
                productParam.getMemberPriceList(),
                productId);
        // 阶梯价格
        relateAndInsertList(
                productLadderMapper,
                PmsProductLadder::setProductId,
                productParam.getProductLadderList(),
                productId);
        // 满减价格
        relateAndInsertList(
                productFullReductionMapper,
                PmsProductFullReduction::setProductId,
                productParam.getProductFullReductionList(),
                productId);
        // sku库存
        skuService.update(productId, productParam.getSkuStockList());
        saveAssociations(productId, productParam);
        // 属性值
        relateAndInsertList(
                productAttributeValueMapper,
                PmsProductAttributeValue::setProductId,
                productParam.getProductAttributeValueList(),
                productId);
        return 1;
    }

    @Override
    @Transactional
    public int update(Long id, PmsProductParam productParam) {
        PmsProduct product = new PmsProduct();
        BeanUtils.copyProperties(productParam, product);
        product.setId(id);
        var current =
                productMapper.selectOne(
                        new LambdaQueryWrapper<PmsProduct>()
                                .select(PmsProduct::getId, PmsProduct::getProductSn)
                                .eq(PmsProduct::getId, id)
                                .last("FOR UPDATE"));
        if (current == null) throw new ApiException("商品不存在");
        if (product.getProductSn() == null) product.setProductSn(current.getProductSn());
        productMapper.updateById(product);
        if (productParam.getMemberPriceList() != null) {
            memberPriceMapper.delete(
                    new LambdaQueryWrapper<PmsMemberPrice>().eq(PmsMemberPrice::getProductId, id));
            relateAndInsertList(
                    memberPriceMapper,
                    PmsMemberPrice::setProductId,
                    productParam.getMemberPriceList(),
                    id);
        }
        if (productParam.getProductLadderList() != null) {
            productLadderMapper.delete(
                    new LambdaQueryWrapper<PmsProductLadder>()
                            .eq(PmsProductLadder::getProductId, id));
            relateAndInsertList(
                    productLadderMapper,
                    PmsProductLadder::setProductId,
                    productParam.getProductLadderList(),
                    id);
        }
        if (productParam.getProductFullReductionList() != null) {
            productFullReductionMapper.delete(
                    new LambdaQueryWrapper<PmsProductFullReduction>()
                            .eq(PmsProductFullReduction::getProductId, id));
            relateAndInsertList(
                    productFullReductionMapper,
                    PmsProductFullReduction::setProductId,
                    productParam.getProductFullReductionList(),
                    id);
        }
        if (productParam.getProductAttributeValueList() != null) {
            productAttributeValueMapper.delete(
                    new LambdaQueryWrapper<PmsProductAttributeValue>()
                            .eq(PmsProductAttributeValue::getProductId, id));
            relateAndInsertList(
                    productAttributeValueMapper,
                    PmsProductAttributeValue::setProductId,
                    productParam.getProductAttributeValueList(),
                    id);
        }
        skuService.update(id, productParam.getSkuStockList());
        saveAssociations(id, productParam);
        return 1;
    }

    @Override
    public Map<String, List<ProductService.Option>> editorOptions() {
        RowMapper<ProductService.Option> option =
                (row, i) -> new ProductService.Option(row.getLong(1), row.getString(2));
        return Map.of(
                "subjects",
                        jdbc.query("SELECT id,title FROM cms_subject ORDER BY title,id", option),
                "areas",
                        jdbc.query(
                                "SELECT id,name FROM cms_prefrence_area ORDER BY name,id", option),
                "attributes",
                        jdbc.query(
                                "SELECT id,name FROM pms_product_attribute ORDER BY name,id",
                                option),
                "levels", jdbc.query("SELECT id,name FROM ums_member_level ORDER BY id", option));
    }

    @Override
    public PmsProductResult getUpdateInfo(Long id) {
        PmsProduct product = productMapper.selectById(id);
        if (product == null) return null;
        PmsProductResult result = new PmsProductResult();
        BeanUtils.copyProperties(product, result);
        result.setSubjectIds(
                jdbc.queryForList(
                        "SELECT subject_id FROM cms_subject_product_relation WHERE product_id=?",
                        Long.class,
                        id));
        result.setPreferenceAreaIds(
                jdbc.queryForList(
                        "SELECT prefrence_area_id FROM cms_prefrence_area_product_relation WHERE"
                            + " product_id=?",
                        Long.class,
                        id));
        // 填充关联数据
        result.setMemberPriceList(memberPriceMapper.selectList(
                new LambdaQueryWrapper<PmsMemberPrice>().eq(PmsMemberPrice::getProductId, id)));
        result.setProductLadderList(productLadderMapper.selectList(
                new LambdaQueryWrapper<PmsProductLadder>().eq(PmsProductLadder::getProductId, id)));
        result.setProductFullReductionList(productFullReductionMapper.selectList(
                new LambdaQueryWrapper<PmsProductFullReduction>().eq(PmsProductFullReduction::getProductId, id)));
        result.setSkuStockList(skuStockMapper.selectList(
                new LambdaQueryWrapper<PmsSkuStock>().eq(PmsSkuStock::getProductId, id)));
        result.setProductAttributeValueList(productAttributeValueMapper.selectList(
                new LambdaQueryWrapper<PmsProductAttributeValue>().eq(PmsProductAttributeValue::getProductId, id)));
        // 设置父分类id
        if (product.getProductCategoryId() != null) {
            jdbc
                    .queryForList(
                            "SELECT parent_id FROM pms_product_category WHERE id=?",
                            Long.class,
                            product.getProductCategoryId())
                    .stream()
                    .filter(Objects::nonNull)
                    .findFirst()
                    .ifPresent(result::setCateParentId);
        }
        return result;
    }

    @Override
    public Page<PmsProduct> simpleList(String keyword, Integer pageNum, Integer pageSize) {
        Page<PmsProduct> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<PmsProduct> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PmsProduct::getDeleteStatus, 0);
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(PmsProduct::getName, keyword)
                    .or().like(PmsProduct::getProductSn, keyword));
        }
        wrapper.select(PmsProduct::getId, PmsProduct::getName, PmsProduct::getProductSn,
                PmsProduct::getPrice, PmsProduct::getPic);
        return productMapper.selectPage(page, wrapper);
    }

    @Override
    public int updateVerifyStatus(List<Long> ids, Integer verifyStatus, String detail) {
        PmsProduct record = new PmsProduct();
        record.setVerifyStatus(verifyStatus);
        return productMapper.update(record,
                new LambdaUpdateWrapper<PmsProduct>().in(PmsProduct::getId, ids));
    }

    @Override
    public int updatePublishStatus(List<Long> ids, Integer publishStatus) {
        PmsProduct record = new PmsProduct();
        record.setPublishStatus(publishStatus);
        return productMapper.update(record,
                new LambdaUpdateWrapper<PmsProduct>().in(PmsProduct::getId, ids));
    }

    @Override
    public int updateRecommendStatus(List<Long> ids, Integer recommendStatus) {
        PmsProduct record = new PmsProduct();
        record.setRecommandStatus(recommendStatus);
        return productMapper.update(record,
                new LambdaUpdateWrapper<PmsProduct>().in(PmsProduct::getId, ids));
    }

    @Override
    public int updateNewStatus(List<Long> ids, Integer newStatus) {
        PmsProduct record = new PmsProduct();
        record.setNewStatus(newStatus);
        return productMapper.update(record,
                new LambdaUpdateWrapper<PmsProduct>().in(PmsProduct::getId, ids));
    }

    @Override
    public int updateDeleteStatus(List<Long> ids, Integer deleteStatus) {
        return productMapper.update(
                null,
                new LambdaUpdateWrapper<PmsProduct>()
                        .in(PmsProduct::getId, ids)
                        .set(PmsProduct::getDeleteStatus, deleteStatus));
    }

    @Override
    public PmsProduct getById(Long id) {
        return productMapper.selectById(id);
    }

    @Override
    public List<PmsProduct> listByIds(List<Long> ids) {
        if (CollectionUtils.isEmpty(ids)) return List.of();
        LambdaQueryWrapper<PmsProduct> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(PmsProduct::getId, ids);
        applyListProjection(wrapper);
        return productMapper.selectList(wrapper);
    }

    @Override
    public List<PmsProduct> listAll() {
        return productMapper.selectList(null);
    }

    private void applyListProjection(LambdaQueryWrapper<PmsProduct> wrapper) {
        wrapper.select(PmsProduct.class, info -> !HEAVY_TEXT_COLUMNS.contains(info.getColumn()));
    }

    private void saveAssociations(Long id, PmsProductParam param) {
        if (param.getSubjectIds() != null) {
            jdbc.update("DELETE FROM cms_subject_product_relation WHERE product_id=?", id);
            for (Long subject : new LinkedHashSet<>(param.getSubjectIds())) {
                if (jdbc.update(
                                "INSERT INTO cms_subject_product_relation(product_id,subject_id)"
                                    + " SELECT ?,id FROM cms_subject WHERE id=?",
                                id,
                                subject)
                        != 1) throw new ApiException("专题不存在");
            }
        }
        if (param.getPreferenceAreaIds() != null) {
            jdbc.update("DELETE FROM cms_prefrence_area_product_relation WHERE product_id=?", id);
            for (Long area : new LinkedHashSet<>(param.getPreferenceAreaIds())) {
                if (jdbc.update(
                                "INSERT INTO"
                                    + " cms_prefrence_area_product_relation(product_id,prefrence_area_id)"
                                    + " SELECT ?,id FROM cms_prefrence_area WHERE id=?",
                                id,
                                area)
                        != 1) throw new ApiException("优选专区不存在");
            }
        }
    }

    /** 建立关系并批量插入 */
    private <T> void relateAndInsertList(
            BaseMapper<T> mapper, BiConsumer<T, Long> setProduct, List<T> rows, Long productId) {
        if (rows == null) return;
        for (var row : rows) {
            setProduct.accept(row, productId);
            mapper.insert(row);
        }
    }

}
