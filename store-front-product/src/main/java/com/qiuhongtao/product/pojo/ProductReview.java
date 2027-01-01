package com.qiuhongtao.product.pojo;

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
import java.util.Date;

/**
 * 商品评价（仅购买并支付成功的用户可以评价，每个用户对同一商品保留一条评价）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("product_review")
@JsonIgnoreProperties(ignoreUnknown = true)
public class ProductReview implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @JsonProperty("review_id")
    private Long reviewId;

    @JsonProperty("product_id")
    private Integer productId;

    @JsonProperty("user_id")
    private Integer userId;

    /** 展示用昵称（取 JWT 用户名，避免暴露手机号等信息） */
    @JsonProperty("user_name")
    private String userName;

    /** 关联的已支付订单号（同一用户多次购买时记录首次满足条件的订单） */
    @JsonProperty("order_id")
    private Long orderId;

    /** 1~5 星 */
    private Integer rating;

    private String content;

    @JsonProperty("created_at")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date createdAt;
}
