package com.mall.app.checkout;

import static org.assertj.core.api.Assertions.*;

import com.alipay.api.internal.util.AlipaySignature;
import com.mall.common.exception.ApiException;
import com.mall.module.payment.service.AlipayGateway;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.TreeMap;

class AlipaySignatureTest {
    @Test
    void verifyRsa2AndMerchantFieldsWithAnEphemeralKey() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keys = generator.generateKeyPair();
        var pub = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
        var priv = Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());
        var gateway =
                new AlipayGateway(
                        "sample-app",
                        "sample-seller",
                        priv,
                        pub,
                        "https://example.test/gateway",
                        "https://example.test/notify",
                        "https://example.test/order/{orderId}");
        var form = new TreeMap<String, String>();
        form.put("app_id", "sample-app");
        form.put("seller_id", "sample-seller");
        form.put("trade_status", "TRADE_SUCCESS");
        form.put("total_amount", "10.50");
        form.put("out_trade_no", "order-1");
        form.put("trade_no", "trade-1");
        var signature =
                AlipaySignature.rsaSign(
                        AlipaySignature.getSignContent(form), priv, "UTF-8", "RSA2");
        form.put("sign_type", "RSA2");
        form.put("sign", signature);
        assertThat(gateway.notification(form).amount())
                .isEqualByComparingTo(new BigDecimal("10.50"));
        form.put("total_amount", "11.50");
        assertThatThrownBy(() -> gateway.notification(form)).isInstanceOf(ApiException.class);
        form.put("seller_id", "another");
        assertThatThrownBy(() -> gateway.notification(form)).isInstanceOf(ApiException.class);
    }
}
