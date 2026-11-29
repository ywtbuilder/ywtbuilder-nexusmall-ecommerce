package com.mall.app.checkout;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.mall.app.controller.OrderController;
import com.mall.app.service.OrderPayments;
import com.mall.common.exception.ApiException;
import com.mall.module.cart.service.CartCheckout;
import com.mall.module.cart.service.impl.CartServiceImpl;
import com.mall.module.marketing.entity.SmsCoupon;
import com.mall.module.marketing.service.CheckoutCoupons;
import com.mall.module.marketing.service.CouponService;
import com.mall.module.marketing.service.FlashOffers;
import com.mall.module.marketing.service.FlashPromotionProductRelationService;
import com.mall.module.marketing.service.impl.CouponServiceImpl;
import com.mall.module.marketing.service.impl.FlashPromotionProductRelationServiceImpl;
import com.mall.module.member.checkout.MemberCheckout;
import com.mall.module.member.entity.UmsMember;
import com.mall.module.member.service.MemberService;
import com.mall.module.order.dto.CheckoutRequest;
import com.mall.module.order.mapper.OmsOrderMapper;
import com.mall.module.order.service.CheckoutService;
import com.mall.module.order.service.PortalOrderService;
import com.mall.module.order.service.impl.PortalOrderServiceImpl;
import com.mall.module.payment.mapper.OmsPaymentLogMapper;
import com.mall.module.payment.service.AlipayGateway;
import com.mall.module.product.dto.PmsProductParam;
import com.mall.module.product.entity.PmsProductFullReduction;
import com.mall.module.product.entity.PmsSkuStock;
import com.mall.module.product.service.BrandService;
import com.mall.module.product.service.CatalogPromotions;
import com.mall.module.product.service.CheckoutInventory;
import com.mall.module.product.service.ProductService;
import com.mall.module.product.service.impl.BrandServiceImpl;
import com.mall.module.product.service.impl.ProductServiceImpl;
import com.mall.module.product.service.impl.SkuStockServiceImpl;

import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

@SpringJUnitConfig(CheckoutFlowTest.Config.class)
@TestPropertySource(properties = "mall.payment.mode=alipay")
class CheckoutFlowTest {
    @Configuration
    @EnableTransactionManagement
    @MapperScan({
        "com.mall.module.cart.mapper",
        "com.mall.module.member.mapper",
        "com.mall.module.product.mapper",
        "com.mall.module.order.mapper",
        "com.mall.module.marketing.mapper",
        "com.mall.module.payment.mapper"
    })
    @Import({
        CheckoutService.class,
        CartCheckout.class,
        CartServiceImpl.class,
        CheckoutInventory.class,
        MemberCheckout.class,
        CheckoutCoupons.class,
        FlashOffers.class,
        CouponServiceImpl.class,
        FlashPromotionProductRelationServiceImpl.class,
        BrandServiceImpl.class,
        CatalogPromotions.class,
        PortalOrderServiceImpl.class,
        OrderPayments.class,
        ProductServiceImpl.class,
        SkuStockServiceImpl.class
    })
    static class Config {
        @Bean
        DataSource ds() {
            var ds = new JdbcDataSource();
            ds.setURL(
                    "jdbc:h2:mem:checkout;MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE;DB_CLOSE_DELAY=-1");
            return ds;
        }

        @Bean
        SqlSessionFactory factory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            var global = new GlobalConfig();
            var database = new GlobalConfig.DbConfig();
            database.setLogicDeleteField("deleteStatus");
            global.setDbConfig(database);
            factory.setGlobalConfig(global);
            return factory.getObject();
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        JdbcTemplate jdbc(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        AlipayGateway gateway() {
            return mock(AlipayGateway.class);
        }
    }

    @Autowired JdbcTemplate db;
    @Autowired CheckoutService checkout;
    @Autowired PortalOrderService orders;
    @Autowired ProductService catalog;
    @Autowired OrderPayments payments;
    @Autowired AlipayGateway gateway;

    private void emptyDatabase() throws Exception {
        db.execute("DROP ALL OBJECTS");
        String ddl =
                migration("00_schema.sql")
                        .replaceAll("(?i) CHARACTER SET \\w+ COLLATE \\w+", "")
                        .replaceAll("(?im)\\) ENGINE = InnoDB[^\\r\\n]*;", ");")
                        .replace(" USING BTREE", "");
        run(ddl);
        db.execute("ALTER TABLE oms_order ADD payment_id VARCHAR(64)");
        db.execute("ALTER TABLE ums_member ADD avatar_url VARCHAR(500)");
        String v2 = migration("V2__v3_schema_additions.sql");
        run(v2.substring(v2.indexOf("CREATE TABLE IF NOT EXISTS oms_payment_log")));
        run(migration("V10__checkout_reservations.sql"));
    }

    @BeforeEach
    void fixture() throws Exception {
        reset(gateway);
        emptyDatabase();
        db.update(
                "INSERT INTO ums_member(id,username,integration,member_level_id)"
                        + " VALUES(1,'buyer',500,1),(2,'guest',100,1)");
        db.update(
                "INSERT INTO ums_member_receive_address(id,member_id,name,phone_number)"
                        + " VALUES(7,1,'Buyer','123'),(8,2,'Guest','456')");
        db.update(
                "INSERT INTO"
                    + " pms_product(id,name,product_sn,price,stock,product_category_id,publish_status,delete_status)"
                    + " VALUES(10,'A','A',35,6,1,1,0),(20,'B','B',15,4,2,1,0)");
        db.update(
                "INSERT INTO pms_sku_stock(id,product_id,sku_code,price,stock,lock_stock)"
                        + " VALUES(12,10,'A1',30,8,0)");
        db.update(
                "INSERT INTO"
                    + " oms_cart_item(id,member_id,product_id,product_sku_id,price,quantity,delete_status)"
                    + " VALUES(21,1,10,12,1,2,0),(22,1,20,NULL,1,1,0),(23,1,20,NULL,1,1,0),(24,2,10,12,1,1,0)");
        db.update(
                "INSERT INTO sms_coupon(id,name,amount,min_point,use_type,use_count) VALUES(3,'only"
                        + " A',10,50,2,0)");
        db.update("INSERT INTO sms_coupon_product_relation(coupon_id,product_id) VALUES(3,10)");
        db.update(
                "INSERT INTO sms_coupon_history(id,coupon_id,member_id,use_status)"
                        + " VALUES(31,3,1,0)");
        db.update("UPDATE ums_integration_consume_setting SET coupon_status=1");
    }

    @Test
    void minimalSeedsCanBeImportedTwiceOnAnEmptyDatabase() throws Exception {
        emptyDatabase();
        for (int pass = 0; pass < 2; pass++) {
            for (String name :
                    List.of(
                            "V100__seed_admin_and_base_data.sql",
                            "V101__seed_sample_products.sql")) {
                String sql =
                        new ClassPathResource("mall-seeds/" + name)
                                .getContentAsString(StandardCharsets.UTF_8);
                // H2 uses DATEADD for the equivalent MySQL DATE_ADD expression.
                run(
                        sql.replaceAll(
                                "DATE_ADD\\(NOW\\(\\), INTERVAL (\\d+) DAY\\)",
                                "DATEADD('DAY', $1, CURRENT_TIMESTAMP)"));
            }
        }
        assertThat(n("SELECT COUNT(*) FROM ums_admin WHERE username='admin'")).isOne();
        assertThat(n("SELECT COUNT(*) FROM pms_product WHERE publish_status=1")).isPositive();
        assertThat(
                        n(
                                "SELECT COUNT(*) FROM sms_coupon_product_category_relation WHERE"
                                        + " coupon_id=2 AND product_category_id=11"))
                .isOne();
        assertThat(
                        n(
                                "SELECT COUNT(*) FROM pms_sku_stock s JOIN pms_product p ON"
                                        + " p.id=s.product_id"))
                .isPositive();
    }

    @Test
    void buyerEndpointsReturnTheQuotedAmountAndLineItemsWithoutAnHttpServer() throws Exception {
        var members = mock(MemberService.class);
        var buyer = new UmsMember();
        buyer.setId(1L);
        when(members.getMemberByUsername("buyer")).thenReturn(buyer);
        var context = SecurityContextHolder.getContext();
        context.setAuthentication(new TestingAuthenticationToken("buyer", null));
        var mvc =
                MockMvcBuilders.standaloneSetup(
                                new OrderController(orders, members, checkout, payments))
                        .build();
        try {
            mvc.perform(
                            MockMvcRequestBuilders.get("/order/confirm")
                                    .param("cartIds", "21,22")
                                    .param("couponHistoryId", "31")
                                    .param("useIntegration", "100"))
                    .andExpect(
                            MockMvcResultMatchers.jsonPath("$.data.calcAmount.payAmount")
                                    .value(64.0));
            mvc.perform(
                            MockMvcRequestBuilders.post("/order/generateOrder")
                                    .contentType("application/json")
                                    .content(
                                            """
{"cartIds":[21,22],"memberReceiveAddressId":7,"couponHistoryId":31,"useIntegration":100,"expectedPayAmount":64,"requestKey":"via-web"}
"""))
                    .andExpect(MockMvcResultMatchers.jsonPath("$.code").value(200));
            int id = n("SELECT id FROM oms_order");
            mvc.perform(MockMvcRequestBuilders.get("/order/detail/" + id))
                    .andExpect(
                            MockMvcResultMatchers.jsonPath("$.data.orderItemList.length()")
                                    .value(2));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String migration(String name) throws IOException {
        return new ClassPathResource("mall-migrations/" + name)
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private void run(String sql) throws Exception {
        try (var conn = db.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(
                    conn,
                    new EncodedResource(
                            new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)),
                            StandardCharsets.UTF_8));
        }
    }

    private int n(String sql) {
        return db.queryForObject(sql, Integer.class);
    }

    private CheckoutRequest request(String key) {
        return new CheckoutRequest(
                List.of(21L, 22L), 7L, null, 31L, 100, null, key, new BigDecimal("64.00"));
    }

    @Test
    void checkoutAndCancelRestoreEveryReservationExactlyOnce() {
        var r = request("retry");
        assertThat(checkout.confirm(1, r).calcAmount().payAmount()).isEqualByComparingTo("64");
        var order = checkout.place(1, r);
        assertThat(checkout.place(1, r).getId()).isEqualTo(order.getId());
        assertThat(n("SELECT COUNT(*) FROM oms_order_item")).isEqualTo(2);
        assertThat(
                        db.queryForObject(
                                "SELECT SUM(real_amount) FROM oms_order_item", BigDecimal.class))
                .isEqualByComparingTo("64");
        assertThat(n("SELECT COUNT(*) FROM oms_cart_item WHERE member_id=1 AND delete_status=0"))
                .isEqualTo(1);
        assertThat(n("SELECT lock_stock FROM pms_sku_stock WHERE id=12")).isEqualTo(2);
        assertThat(n("SELECT stock FROM pms_product WHERE id=20")).isEqualTo(3);
        assertThat(n("SELECT integration FROM ums_member WHERE id=1")).isEqualTo(400);
        assertThat(n("SELECT use_status FROM sms_coupon_history WHERE id=31")).isEqualTo(1);
        assertThat(orders.cancelOrder(order.getId(), 2L)).isZero();
        assertThat(orders.cancelOrder(order.getId(), 1L)).isOne();
        assertThat(orders.cancelOrder(order.getId(), 1L)).isZero();
        assertThat(n("SELECT lock_stock FROM pms_sku_stock WHERE id=12")).isZero();
        assertThat(n("SELECT stock FROM pms_product WHERE id=20")).isEqualTo(4);
        assertThat(n("SELECT integration FROM ums_member WHERE id=1")).isEqualTo(500);
        assertThat(n("SELECT use_status FROM sms_coupon_history WHERE id=31")).isZero();
    }

    @Test
    void localAndDisabledPaymentModes() {
        var id = checkout.place(1, request("modes")).getId();
        var disabled =
                new OrderPayments(orders, orderMapper, paymentLogs, Optional.empty(), "disabled");
        assertThatThrownBy(() -> disabled.create(1, id, 1)).isInstanceOf(ApiException.class);
        var local = new OrderPayments(orders, orderMapper, paymentLogs, Optional.empty(), "mock");
        var template = new TransactionTemplate(tx);
        assertThat(template.execute(status -> local.create(1, id, 1)).paid()).isTrue();
        assertThat(template.execute(status -> local.create(1, id, 1)).paid()).isTrue();
        assertThatThrownBy(() -> local.notify(Map.of())).isInstanceOf(ApiException.class);
        assertThat(n("SELECT COUNT(*) FROM oms_payment_log")).isOne();
        assertThat(n("SELECT sale FROM pms_sku_stock")).isEqualTo(2);
    }

    @Autowired OmsOrderMapper orderMapper;
    @Autowired OmsPaymentLogMapper paymentLogs;
    @Autowired PlatformTransactionManager tx;

    @Test
    void staleQuotesAndForeignAddressesOrCartLinesAreRejected() {
        assertThatThrownBy(
                        () ->
                                checkout.place(
                                        1,
                                        new CheckoutRequest(
                                                List.of(24L), 7L, null, null, 0, null, "f", null)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(
                        () ->
                                checkout.place(
                                        1,
                                        new CheckoutRequest(
                                                List.of(21L), 8L, null, null, 0, null, "a", null)))
                .isInstanceOf(ApiException.class);
        db.update("UPDATE pms_sku_stock SET price=35");
        assertThatThrownBy(() -> checkout.place(1, request("stale")))
                .isInstanceOf(ApiException.class);
        assertThat(n("SELECT COUNT(*) FROM oms_order")).isZero();
        assertThat(n("SELECT lock_stock FROM pms_sku_stock")).isZero();
    }

    @Test
    void flashQuotaFailureRollsBackAndCancelReturnsQuota() {
        var today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        db.update(
                "INSERT INTO sms_flash_promotion(id,status,start_date,end_date) VALUES(4,1,?,?)",
                today,
                today);
        db.update(
                "INSERT INTO sms_flash_promotion_session(id,status,start_time,end_time)"
                        + " VALUES(5,1,'00:00:00','23:59:59')");
        db.update(
                "INSERT INTO"
                    + " sms_flash_promotion_product_relation(id,flash_promotion_id,flash_promotion_session_id,product_id,flash_promotion_price,flash_promotion_count,flash_promotion_limit)"
                    + " VALUES(6,4,5,10,12,4,1)");
        var r =
                new CheckoutRequest(
                        List.of(21L), 7L, null, null, 0, null, "flash", new BigDecimal("24"));
        assertThatThrownBy(() -> checkout.place(1, r)).isInstanceOf(ApiException.class);
        assertThat(n("SELECT COUNT(*) FROM oms_order_item")).isZero();
        assertThat(n("SELECT lock_stock FROM pms_sku_stock")).isZero();
        assertThat(n("SELECT flash_promotion_count FROM sms_flash_promotion_product_relation"))
                .isEqualTo(4);
        db.update("UPDATE sms_flash_promotion_product_relation SET flash_promotion_limit=2");
        var order = checkout.place(1, r);
        assertThat(n("SELECT flash_promotion_count FROM sms_flash_promotion_product_relation"))
                .isEqualTo(2);
        assertThat(n("SELECT quantity FROM sms_flash_allocation")).isEqualTo(2);
        assertThatThrownBy(() -> flashAdmin.delete(6L)).isInstanceOf(ApiException.class);
        orders.cancelOrder(order.getId());
        assertThat(n("SELECT flash_promotion_count FROM sms_flash_promotion_product_relation"))
                .isEqualTo(4);
        assertThat(n("SELECT COUNT(*) FROM sms_flash_allocation")).isZero();
    }

    @Test
    void catalogPromotionsUseTheMemberAndCombinedSkuQuantities() {
        var r = new CheckoutRequest(List.of(21L), 7L, null, null, 0, null, null, null);
        db.update("UPDATE pms_product SET promotion_type=2 WHERE id=10");
        db.update(
                "INSERT INTO pms_member_price(product_id,member_level_id,member_price)"
                        + " VALUES(10,1,24)");
        assertThat(checkout.confirm(1, r).calcAmount().payAmount()).isEqualByComparingTo("48");
        db.update("UPDATE pms_product SET promotion_type=3 WHERE id=10");
        db.update("INSERT INTO pms_product_ladder(product_id,count,discount) VALUES(10,2,0.80)");
        assertThat(checkout.confirm(1, r).calcAmount().promotionAmount())
                .isEqualByComparingTo("12");
        db.update("UPDATE pms_product SET promotion_type=4 WHERE id=10");
        db.update(
                "INSERT INTO pms_product_full_reduction(product_id,full_price,reduce_price)"
                        + " VALUES(10,50,15)");
        assertThat(checkout.confirm(1, r).calcAmount().payAmount()).isEqualByComparingTo("45");
        db.update("UPDATE pms_product SET promotion_type=1,promotion_price=17 WHERE id=10");
        assertThat(checkout.confirm(1, r).calcAmount().payAmount()).isEqualByComparingTo("34");
    }

    @Autowired CouponService couponAdmin;
    @Autowired CheckoutCoupons coupons;
    @Autowired BrandService brands;
    @Autowired FlashPromotionProductRelationService flashAdmin;

    @Test
    void couponScopeClaimLimitAndWalletUseTheSameCoupon() {
        var coupon = new SmsCoupon();
        coupon.setUseType(2);
        coupon.setName("For B");
        coupon.setAmount(BigDecimal.ONE);
        coupon.setCount(1);
        coupon.setPerLimit(1);
        coupon.setProductIds(List.of(20L));
        couponAdmin.create(coupon);
        assertThat(couponAdmin.getItem(coupon.getId()).getProductIds()).containsExactly(20L);
        assertThat(coupons.forProduct(10L, 1L)).noneMatch(c -> c.id() == coupon.getId());
        assertThat(coupons.forProduct(20L, 2L)).anyMatch(c -> c.id() == coupon.getId());
        assertThat(couponAdmin.receive(coupon.getId(), 1L, "buyer", 1L)).isOne();
        assertThat(couponAdmin.receive(coupon.getId(), 1L, "buyer", 1L)).isZero();
        assertThat(coupons.wallet(1, 0)).anyMatch(c -> c.couponId() == coupon.getId());
    }

    @Test
    void recommendedBrandsRespectDisplayAndRecommendationFlags() {
        db.update(
                "INSERT INTO pms_brand(id,name,show_status)"
                        + " VALUES(1,'Shown',1),(2,'Hidden',0),(3,'Other',1)");
        db.update("INSERT INTO sms_home_brand(brand_id,recommend_status) VALUES(1,1),(2,1)");
        assertThat(brands.visible(true, 1, 20).getRecords()).extracting("id").containsExactly(1L);
        assertThat(brands.visible(false, 1, 20).getRecords())
                .extracting("id")
                .containsExactly(1L, 3L);
    }

    @Test
    void aConcurrentRetryCreatesOnlyOneOrder() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        Callable<Long> buy =
                () -> {
                    gate.await();
                    return checkout.place(1, request("shared")).getId();
                };
        try {
            var a = pool.submit(buy);
            var b = pool.submit(buy);
            gate.countDown();
            assertThat(a.get(10, TimeUnit.SECONDS)).isEqualTo(b.get(10, TimeUnit.SECONDS));
            assertThat(n("SELECT COUNT(*) FROM oms_order")).isOne();
            assertThat(n("SELECT lock_stock FROM pms_sku_stock")).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void couponThresholdUsesOnlyEligibleGoodsAndPointsRespectSettings() {
        db.update("UPDATE sms_coupon SET min_point=70");
        assertThatThrownBy(() -> checkout.place(1, request("scope")))
                .isInstanceOf(ApiException.class);
        db.update("UPDATE sms_coupon SET min_point=50");
        db.update("UPDATE ums_integration_consume_setting SET coupon_status=0");
        assertThatThrownBy(() -> checkout.place(1, request("stack")))
                .isInstanceOf(ApiException.class);
        assertThat(n("SELECT COUNT(*) FROM oms_order")).isZero();
        assertThat(n("SELECT integration FROM ums_member WHERE id=1")).isEqualTo(500);
    }

    @Test
    void providerAmountAndDuplicateNotificationsAreChecked() {
        var id = checkout.place(1, request("payment")).getId();
        when(gateway.paymentUrl(anyLong(), anyString(), any(), any()))
                .thenReturn("https://example.test/pay");
        var attempt = payments.create(1, id, 1);
        assertThat(attempt.paid()).isFalse();
        var reference = attempt.outTradeNo();
        var body = Map.of("test", "provider");
        when(gateway.notification(body))
                .thenReturn(
                        new AlipayGateway.Trade(
                                "TRADE_SUCCESS", reference, "t1", new BigDecimal("1")));
        assertThatThrownBy(() -> payments.notify(body)).isInstanceOf(ApiException.class);
        when(gateway.query(reference))
                .thenReturn(new AlipayGateway.Trade("WAIT_BUYER_PAY", reference, null, null));
        assertThat(payments.query(1, id).paid()).isFalse();
        assertThat(orders.cancelOrder(id)).isZero();
        when(gateway.notification(body))
                .thenReturn(
                        new AlipayGateway.Trade(
                                "TRADE_SUCCESS", reference, "t1", new BigDecimal("64")));
        payments.notify(body);
        payments.notify(body);
        assertThat(payments.query(1, id).paid()).isTrue();
        assertThat(n("SELECT stock FROM pms_sku_stock")).isEqualTo(6);
        assertThat(n("SELECT lock_stock FROM pms_sku_stock")).isZero();
        assertThat(n("SELECT COUNT(*) FROM oms_payment_log WHERE pay_status=1")).isOne();
    }

    @Test
    void productEditPreservesOmittedCollectionsAndRejectsDeletingReservedSku() {
        db.update("INSERT INTO cms_subject(id,title) VALUES (4,'General')");
        var edit = new PmsProductParam();
        edit.setName("Edited");
        edit.setSubjectIds(List.of(4L));
        catalog.update(10L, edit);
        assertThat(catalog.getUpdateInfo(10L).getSkuStockList().get(0).getId()).isEqualTo(12);
        assertThat(catalog.getUpdateInfo(10L).getSubjectIds()).containsExactly(4L);
        edit = new PmsProductParam();
        var rule = new PmsProductFullReduction();
        rule.setFullPrice(new BigDecimal("100"));
        rule.setReducePrice(BigDecimal.TEN);
        edit.setProductFullReductionList(List.of(rule));
        catalog.update(10L, edit);
        assertThat(catalog.getUpdateInfo(10L).getProductFullReductionList()).hasSize(1);
        checkout.place(1, request("reserved"));
        var sku = new PmsSkuStock();
        sku.setId(12L);
        sku.setPic("/changed");
        var relations = new PmsProductParam();
        relations.setSkuStockList(List.of(sku));
        relations.setSubjectIds(List.of());
        catalog.update(10L, relations);
        assertThat(n("SELECT stock FROM pms_sku_stock")).isEqualTo(8);
        assertThat(catalog.getUpdateInfo(10L).getSubjectIds()).isEmpty();
        relations.setSkuStockList(List.of());
        assertThatThrownBy(() -> catalog.update(10L, relations)).isInstanceOf(ApiException.class);
        assertThat(n("SELECT lock_stock FROM pms_sku_stock")).isEqualTo(2);
    }
}
