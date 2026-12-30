package com.qiuhongtao.product.mapper;

import com.qiuhongtao.pojo.Product;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;


public interface ProductMapper extends BaseMapper<Product> {

    /**
     * 原子预扣库存：只有库存充足时才会更新成功（影响行数=1），并发下不会扣成负数。
     */
    @Update("UPDATE product SET product_num = product_num - #{num}, product_sales = product_sales + #{num} " +
            "WHERE product_id = #{productId} AND product_num >= #{num}")
    int deductStock(@Param("productId") Integer productId, @Param("num") int num);

    /**
     * 释放预扣库存（用于订单取消/超时未支付）。销量做下限保护。
     */
    @Update("UPDATE product SET product_num = product_num + #{num}, " +
            "product_sales = CASE WHEN product_sales >= #{num} THEN product_sales - #{num} ELSE 0 END " +
            "WHERE product_id = #{productId}")
    int releaseStock(@Param("productId") Integer productId, @Param("num") int num);
}
