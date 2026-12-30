package com.qiuhongtao.param;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 清空购物车消息体：只清空指定用户的指定商品，避免客户端伪造购物车 id 删除他人数据。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CartClearParam implements Serializable {

    private Integer userId;
    private List<Integer> productIds;
}
