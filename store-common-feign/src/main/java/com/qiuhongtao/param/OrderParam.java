package com.qiuhongtao.param;

import com.qiuhongtao.vo.CartVo;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.io.Serializable;
import java.util.List;


@JsonIgnoreProperties(ignoreUnknown = true)
@Data
public class OrderParam implements Serializable {

    public static final Long serialVersionUID = 1L;

    @JsonProperty("user_id")
    private Integer userId;
    private List<CartVo> products;
    /**
     * 已废弃：前端传入的价格/总价一律忽略，由订单服务按数据库当前商品售价重新计算。
     */
    private Integer totalPrice;
    /**
     * 客户端生成的请求号（UUID），用于下单幂等：同一用户重复提交同一 request_id 只会生成一笔订单。
     */
    @JsonProperty("request_id")
    private String requestId;

}
