package com.qiuhongtao.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.qiuhongtao.product.pojo.ProductReview;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface ProductReviewMapper extends BaseMapper<ProductReview> {

    @Select("SELECT COALESCE(AVG(rating), 0) FROM product_review WHERE product_id = #{productId}")
    Double avgRating(@Param("productId") Integer productId);
}
