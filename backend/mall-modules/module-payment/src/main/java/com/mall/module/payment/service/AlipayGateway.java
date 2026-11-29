package com.mall.module.payment.service;

import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayClient;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.domain.AlipayTradeCloseModel;
import com.alipay.api.domain.AlipayTradeQueryModel;
import com.alipay.api.domain.AlipayTradeWapPayModel;
import com.alipay.api.internal.util.AlipaySignature;
import com.alipay.api.request.AlipayTradeCloseRequest;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.request.AlipayTradeWapPayRequest;
import com.mall.common.exception.ApiException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

@Service
@ConditionalOnProperty(name = "mall.payment.mode", havingValue = "alipay")
public class AlipayGateway {
    private final AlipayClient client;
    private final String appId, sellerId, publicKey, notifyUrl, returnUrl;

    public AlipayGateway(
            @Value("${mall.payment.app-id}") String appId,
            @Value("${mall.payment.seller-id}") String sellerId,
            @Value("${mall.payment.private-key}") String privateKey,
            @Value("${mall.payment.public-key}") String publicKey,
            @Value("${mall.payment.gateway:https://openapi-sandbox.dl.alipaydev.com/gateway.do}")
                    String gateway,
            @Value("${mall.payment.notify-url}") String notifyUrl,
            @Value("${mall.payment.return-url:}") String returnUrl) {
        if (Stream.of(appId, sellerId, privateKey, publicKey, notifyUrl, gateway)
                .anyMatch(String::isBlank)) throw new IllegalArgumentException("支付宝缺少商户配置");
        this.appId = appId;
        this.sellerId = sellerId;
        this.publicKey = publicKey;
        this.notifyUrl = notifyUrl;
        this.returnUrl = returnUrl;
        this.client =
                new DefaultAlipayClient(
                        gateway, appId, privateKey, "json", "UTF-8", publicKey, "RSA2");
    }

    public String paymentUrl(
            long orderId, String reference, BigDecimal amount, LocalDateTime expires) {
        var model = new AlipayTradeWapPayModel();
        model.setOutTradeNo(reference);
        model.setSubject("NexusMall 订单");
        model.setTotalAmount(amount.toPlainString());
        model.setProductCode("QUICK_WAP_WAY");
        model.setTimeExpire(
                expires.atZone(ZoneId.systemDefault())
                        .withZoneSameInstant(ZoneId.of("Asia/Shanghai"))
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        var request = new AlipayTradeWapPayRequest();
        request.setBizModel(model);
        request.setNotifyUrl(notifyUrl);
        if (!returnUrl.isBlank())
            request.setReturnUrl(returnUrl.replace("{orderId}", Long.toString(orderId)));
        try {
            return client.pageExecute(request, "GET").getBody();
        } catch (AlipayApiException ex) {
            throw new ApiException("无法生成支付宝收银台链接");
        }
    }

    public record Trade(String state, String reference, String tradeNo, BigDecimal amount) {
        public boolean paid() {
            return "TRADE_SUCCESS".equals(state) || "TRADE_FINISHED".equals(state);
        }
    }

    public Trade notification(Map<String, String> params) {
        try {
            if (params.get("total_amount") == null
                    || !appId.equals(params.get("app_id"))
                    || !sellerId.equals(params.get("seller_id"))
                    || !"RSA2".equals(params.get("sign_type"))
                    || !AlipaySignature.rsaCheckV1(
                            new HashMap<>(params), publicKey, "UTF-8", "RSA2"))
                throw new ApiException("支付宝通知校验失败");
            return new Trade(
                    params.get("trade_status"),
                    params.get("out_trade_no"),
                    params.get("trade_no"),
                    new BigDecimal(params.get("total_amount")));
        } catch (AlipayApiException | NumberFormatException ex) {
            throw new ApiException("支付宝通知无效");
        }
    }

    public Trade query(String reference) {
        var model = new AlipayTradeQueryModel();
        model.setOutTradeNo(reference);
        var request = new AlipayTradeQueryRequest();
        request.setBizModel(model);
        try {
            var result = client.execute(request);
            if (!result.isSuccess()) {
                if ("ACQ.TRADE_NOT_EXIST".equals(result.getSubCode()))
                    return new Trade("MISSING", reference, null, null);
                throw new ApiException("支付宝交易查询失败");
            }
            if (!reference.equals(result.getOutTradeNo())) throw new ApiException("支付宝订单号不匹配");
            return new Trade(
                    result.getTradeStatus(),
                    reference,
                    result.getTradeNo(),
                    new BigDecimal(result.getTotalAmount()));
        } catch (AlipayApiException ex) {
            throw new ApiException("暂时无法查询支付宝交易");
        }
    }

    public boolean close(String reference) {
        var model = new AlipayTradeCloseModel();
        model.setOutTradeNo(reference);
        var request = new AlipayTradeCloseRequest();
        request.setBizModel(model);
        try {
            return client.execute(request).isSuccess();
        } catch (AlipayApiException ex) {
            throw new ApiException("暂时无法关闭支付宝交易");
        }
    }
}
