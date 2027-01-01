package com.qiuhongtao.product.service;

import com.qiuhongtao.param.*;
import com.qiuhongtao.param.*;
import com.qiuhongtao.pojo.Product;
import com.qiuhongtao.product.param.ProductParamInteger;
import com.qiuhongtao.utils.R;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;


public interface ProductService extends IService<Product> {
    /**
     * 类别名称,查询商品集合,最多查询7条
     * @param categoryName
     * @return
     */
    Object promo(String categoryName);

    /**
     * 热门商品查询,最多查询7条
     * @param productParamsString
     * @return
     */
    Object hots(ProductParamsString productParamsString);

    /**
     * 查询类别数据集合!
     * 最多返回12条数据
     * @return
     */
    Object clist();

    /**
     * 类别商品查询 前端传递类别集合
     * @param productParamInteger
     * @return
     */
    Object byCategory(ProductParamInteger productParamInteger);

    /**
     * 全部商品查询,可以进行类别集合数据查询业务复用
     * @param productParamInteger
     * @return
     */
    Object all(ProductParamInteger productParamInteger);

    /**
     * 查询商品详情
     * @param productID 商品id
     * @return
     */
    Object detail(Integer productID);

    /**
     * 查询商品图片
     * @param productID
     * @return
     */
    Object pictures(Integer productID);

    /**
     * 查询全部商品信息
     * @return
     */
    List<Product> list();

    /**
     * 关键字商品搜索
     * @param productParamsSearch
     * @return
     */
    Object search(ProductParamsSearch productParamsSearch);

    /**
     * 查询商品集合
     * @param  productIdsParam
     * @return
     */
    List<Product> ids(ProductIdsParam productIdsParam);

    /**
     * 修改商品库存
     * @param productNumberParams
     */
    void batchNumber(List<ProductNumberParam> productNumberParams);

    /**
     * 原子预扣库存（订单服务在创建订单前同步调用；库存不足抛出异常并整体回滚）
     */
    R reserveStock(List<ProductNumberParam> productNumberParams);

    /**
     * 释放预扣库存（订单取消/超时未支付时调用）
     */
    R releaseStock(List<ProductNumberParam> productNumberParams);

    /**
     * 类别对应商品数量
     * @param categoryId
     * @return
     */
    Long categoryCount(Integer categoryId);

    /**
     * 保存商品信息
     * @param productSaveParam
     * @return
     */
    R save(ProductSaveParam productSaveParam);

    /**
     * 商品数据进行更新
     * @param product
     * @return
     */
    R update(Product product);

    /**
     * 移除商品信息
     * @param productId
     * @return
     */
    R remove(Integer productId);

    /**
     * 商品评价列表（公开）：data={list,total,count,avg_rating,current_page,page_size}
     */
    Object reviewList(Integer productId, int currentPage, int pageSize);

    /**
     * 新增商品评价：需登录、已购买并支付过该商品，每人对同一商品仅可评价一次
     */
    Object reviewAdd(Integer productId, Integer rating, String content);
}
