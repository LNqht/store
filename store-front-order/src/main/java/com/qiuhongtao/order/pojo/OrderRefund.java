package com.qiuhongtao.order.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

/**
 * 售后/退款申请（订单支付成功后由用户发起，后台管理员审核）。
 * 说明：审核通过仅代表同意退款，资金退还需人工在支付宝沙箱/商户后台完成，本系统不做自动资金操作。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("order_refund")
@JsonIgnoreProperties(ignoreUnknown = true)
public class OrderRefund implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String STATUS_APPLIED = "APPLIED";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";

    @TableId(type = IdType.AUTO)
    @JsonProperty("refund_id")
    private Long refundId;

    @JsonProperty("order_id")
    private Long orderId;

    @JsonProperty("user_id")
    private Integer userId;

    private String reason;

    private BigDecimal amount;

    /** APPLIED 处理中 / APPROVED 已同意 / REJECTED 已拒绝 */
    private String status;

    @JsonProperty("admin_remark")
    private String adminRemark;

    @JsonProperty("created_at")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date createdAt;

    @JsonProperty("audited_at")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date auditedAt;
}
