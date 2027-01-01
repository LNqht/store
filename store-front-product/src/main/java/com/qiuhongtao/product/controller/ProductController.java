package com.qiuhongtao.product.controller;

import com.qiuhongtao.param.ProductIdsParam;
import com.qiuhongtao.param.ProductNumberParam;
import com.qiuhongtao.param.ProductParamsSearch;
import com.qiuhongtao.param.ProductParamsString;
import com.qiuhongtao.param.ProductSaveParam;
import com.qiuhongtao.pojo.Product;
import com.qiuhongtao.product.param.ProductParamInteger;
import com.qiuhongtao.product.service.ProductService;
import com.qiuhongtao.utils.R;
import com.store.security.InternalTokenValidator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;


@RestController
@RequestMapping("product")
public class ProductController {

    @Autowired
    private ProductService productService;

    @Autowired
    private InternalTokenValidator internalTokenValidator;


    /**
     * 查询全部商品信息,供search服务更新
     * @return
     */
    @GetMapping("list")
    public List<Product> list(){

        return productService.list();
    }


    /**
     * 供收藏服务使用,根据传入的id,查询商品集合!
     * @return
     */
    @PostMapping("ids")
    public List<Product> list(@RequestBody ProductIdsParam productIdsParam){

        return productService.ids(productIdsParam);
    }



    @PostMapping("promo")
    public Object indexPromo(@RequestBody Map<String,String> params){
        String categoryName = params.get("categoryName");
        return productService.promo(categoryName);
    }


    @PostMapping("hots")
    public Object indexHots(@RequestBody ProductParamsString productParamsString){

        return productService.hots(productParamsString);
    }

    @PostMapping("category/list")
    public  Object categoryList(){

        return productService.clist();
    }


    /**
     * 类别查询
     * @param productParamInteger
     * @return
     */
    @PostMapping("bycategory")
    public Object byCategory(@RequestBody ProductParamInteger productParamInteger){

        return productService.byCategory(productParamInteger);
    }

    /**
     * 查询全部商品,可以复用业务!
     * @param productParamInteger
     * @return
     */
    @PostMapping("all")
    public Object all(@RequestBody ProductParamInteger productParamInteger){

        return productService.all(productParamInteger);
    }


    /**
     * 商品评价列表（公开）
     */
    @PostMapping("review/list")
    public Object reviewList(@RequestBody Map<String, Object> param) {
        Object raw = param == null ? null : (param.get("productID") != null ? param.get("productID") : param.get("product_id"));
        if (raw == null) {
            return R.fail("商品ID不能为空");
        }
        int productId;
        try {
            productId = Integer.parseInt(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return R.fail("商品ID格式不正确");
        }
        int currentPage = parseInt(param.get("currentPage"), 1);
        int pageSize = parseInt(param.get("pageSize"), 10);
        return productService.reviewList(productId, currentPage, pageSize);
    }

    /**
     * 新增商品评价（需登录且已购买并支付该商品，每个用户对同一商品仅可评价一次）
     */
    @PostMapping("review/add")
    public Object reviewAdd(@RequestBody Map<String, Object> param) {
        if (com.store.security.AuthContext.userId() == null) {
            return R.NO_LOGIN();
        }
        Object raw = param == null ? null : (param.get("productID") != null ? param.get("productID") : param.get("product_id"));
        if (raw == null) {
            return R.fail("商品ID不能为空");
        }
        int productId;
        try {
            productId = Integer.parseInt(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return R.fail("商品ID格式不正确");
        }
        int rating = parseInt(param.get("rating"), 0);
        Object content = param.get("content");
        return productService.reviewAdd(productId, rating <= 0 ? null : rating, content == null ? null : String.valueOf(content));
    }

    private static int parseInt(Object value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    @PostMapping("detail")
    public Object detail(@RequestBody Map<String,Integer> param){
        Integer productID = param.get("productID");
        return productService.detail(productID);
    }

    @PostMapping("pictures")
    public Object productPictures(@RequestBody Map<String,Integer> param){
        Integer productID = param.get("productID");
        return productService.pictures(productID);
    }


    @PostMapping("search")
    public Object search(@RequestBody ProductParamsSearch productParamsSearch){

        return productService.search(productParamsSearch);
    }

    /**
     * 类别服务调用管理调用
     */
    @PostMapping("/category/count")
    public Long categoryCount(@RequestBody Integer categoryId){

        return productService.categoryCount(categoryId);
    }


    @PostMapping("save")
    public R save(@RequestBody ProductSaveParam productSaveParam){
        return productService.save(productSaveParam);
    }


    @PostMapping("update")
    public R update(@RequestBody Product product){
        return productService.update(product);
    }

    @PostMapping("remove")
    public R remove(@RequestBody Integer productId){

        return productService.remove(productId);
    }

    /**
     * 内部接口：订单服务预扣库存。仅持有 X-Internal-Token 的服务可调用。
     */
    @PostMapping("reserve")
    public R reserve(@RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
                     @RequestBody List<ProductNumberParam> productNumberParams) {
        if (!internalTokenValidator.isValid(internalToken)) {
            return R.fail("无权调用内部接口");
        }
        try {
            return productService.reserveStock(productNumberParams);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.fail(e.getMessage());
        }
    }

    /**
     * 内部接口：订单取消/超时释放预扣库存。
     */
    @PostMapping("release")
    public R release(@RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
                     @RequestBody List<ProductNumberParam> productNumberParams) {
        if (!internalTokenValidator.isValid(internalToken)) {
            return R.fail("无权调用内部接口");
        }
        try {
            return productService.releaseStock(productNumberParams);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return R.fail(e.getMessage());
        }
    }

}
