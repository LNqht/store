package com.qiuhongtao.vo;

import com.qiuhongtao.pojo.Order;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;


@JsonIgnoreProperties(ignoreUnknown = true)
@Data
public class OrderVo extends Order {

    @JsonProperty("product_name")
    private String productName;
    @JsonProperty("product_picture")
    private String productPicture;
    @JsonProperty("pay_status")
    private String payStatus;
    @JsonProperty("total_amount")
    private BigDecimal totalAmount;

}
