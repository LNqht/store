package com.qiuhongtao.order.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

/**
 * 订单支付主记录（一个订单号一行，orders 表仍保留每个商品一行的明细）。
 * 注意：需要在 store_order 库执行 sql/hardening.sql 创建 order_payment 表。
 */
@Data
@TableName("order_payment")
public class OrderPayment implements Serializable {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_PAID = "PAID";
    public static final String STATUS_CANCELLED = "CANCELLED";
    /** 已通过售后申请并由支付宝原路退款成功 */
    public static final String STATUS_REFUNDED = "REFUNDED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private Integer userId;
    private BigDecimal totalAmount;
    private String status;
    private String idempotencyKey;
    private String alipayTradeNo;
    private Integer stockReleased;
    private Date createdAt;
    private Date paidAt;
    private Date closedAt;
}
