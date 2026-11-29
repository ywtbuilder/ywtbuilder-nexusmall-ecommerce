package com.mall.module.order.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mall.module.order.dto.OmsOrderDetail;
import com.mall.module.order.entity.OmsOrder;

/**
 * 前台订单服务
 */
public interface PortalOrderService {

    /** 用户支付成功回调 */
    int paySuccess(Long orderId, Integer payType);

    OmsOrder lockOrder(Long orderId);

    /** 自动取消超时订单 */
    int cancelTimeOutOrder();

    /** 系统取消订单（超时/管理员，无所有权校验） */
    int cancelOrder(Long orderId);

    /** 用户取消订单（含所有权校验） */
    int cancelOrder(Long orderId, Long memberId);

    /** 按状态分页获取当前会员的订单列表（按 memberId 隔离，含订单项） */
    Page<OmsOrderDetail> list(Long memberId, Integer status, Integer pageNum, Integer pageSize);

    /** 获取订单详情（含所有权校验） */
    OmsOrderDetail detail(Long orderId, Long memberId);

    /** 用户确认收货（含所有权校验） */
    int confirmReceiveOrder(Long orderId, Long memberId);

    /** 用户删除订单（含所有权校验） */
    int deleteOrder(Long orderId, Long memberId);
}
