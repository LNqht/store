package com.qiuhongtao.product.service.impl;

import com.qiuhongtao.clients.*;
import com.qiuhongtao.param.*;
import com.qiuhongtao.clients.*;
import com.qiuhongtao.param.*;
import com.qiuhongtao.pojo.Carousel;
import com.qiuhongtao.pojo.Category;
import com.qiuhongtao.pojo.Picture;
import com.qiuhongtao.pojo.Product;
import com.qiuhongtao.product.mapper.PictureMapper;
import com.qiuhongtao.product.mapper.ProductMapper;
import com.qiuhongtao.product.mapper.ProductReviewMapper;
import com.qiuhongtao.product.pojo.ProductReview;
import com.qiuhongtao.product.param.ProductParamInteger;
import com.qiuhongtao.product.service.ProductService;
import com.qiuhongtao.utils.R;
import com.store.security.AuthContext;
import org.springframework.dao.DuplicateKeyException;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.stream.Collectors;


@Service
@Slf4j
public class ProductServiceImpl extends ServiceImpl<ProductMapper,Product> implements ProductService {

    @Autowired
    private ProductMapper productMapper;

    @Autowired
    private PictureMapper pictureMapper;

    @Autowired
    private SearchClient searchClient;

    //导入客户端
    @Autowired
    private CategoryClient categoryClient;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private OrderClient orderClient;

    @Autowired
    private ProductReviewMapper productReviewMapper;

    @Autowired
    private CartClient cartClient;

    @Autowired
    private CollectClient collectClient;

    /**
     * 类别名称,查询商品集合,最多查询7条
     * @param categoryName
     * @return
     */
    @Cacheable(value = "list.product",key = "#categoryName")
    @Override
    public Object promo(String categoryName) {

        //调用category-service,查询名称对应的类别信息
        Category category = categoryClient.detail(categoryName);
        //根据类别id查询商品集合,最多查询7条!
        if (category == null){
            return R.fail("查询失败");
        }
        Integer categoryId = category.getCategoryId();

        QueryWrapper<Product> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("category_id",categoryId);
        queryWrapper.orderByDesc("product_sales");

        IPage<Product> page = new Page<>(1,7);

        IPage<Product> iPage = productMapper.selectPage(page, queryWrapper);
        //结果封装
        List<Product> records = iPage.getRecords();
        long total = iPage.getTotal();
        System.out.println("total = " + total);

        log.info("ProductServiceImpl.promo业务结束，结果:{}",records);
        return R.ok(records);
    }

    /**
     * 热门商品查询,最多查询7条
     *
     * @param productParamsString
     * @return
     */
    @Cacheable(value = "list.product",key = "#productParamsString.categoryName")
    @Override
    public Object hots(ProductParamsString productParamsString) {

        //调用category-service,查询名称对应的类别id
        List<Integer> ids = categoryClient.names(productParamsString);

        //根据类别id查询商品集合,最多查询7条!
        if ( ids == null || ids.size() == 0){
            return R.fail("查询失败");
        }

        QueryWrapper<Product> queryWrapper = new QueryWrapper<>();
        queryWrapper.in("category_id",ids);
        queryWrapper.orderByDesc("product_sales");

        IPage<Product> page = new Page<>(1,7);

        IPage<Product> iPage = productMapper.selectPage(page, queryWrapper);
        //结果封装
        List<Product> records = iPage.getRecords();
        long total = iPage.getTotal();
        System.out.println("total = " + total);

        log.info("ProductServiceImpl.hots业务结束，结果:{}",records);
        return R.ok(records);
    }
    /**
     * 查询类别数据集合!
     * @return
     */

    @Override
    @Cacheable(value = "list.category",key = "#root.methodName")
    public Object clist() {

        //1.查询类别数据集合 调用类别服务
        List<Category> list = categoryClient.list();
        //2.结果封装
        R data = R.ok(list);

        log.info("ProductServiceImpl.clist业务结束，结果:{}",data);

        return data;
    }

    /**
     * 类别商品查询 前端传递类别集合
     * @param productParamInteger
     * @return
     */
    @Cacheable(value = "list.product",key =
                                        "#productParamInteger.categoryID+" +
                                        "'-'+#productParamInteger.currentPage+" +
                                        "'-'+#productParamInteger.pageSize")
    @Override
    public Object byCategory(ProductParamInteger productParamInteger) {

        //1.拆分请求参数
        List<Integer> categoryID = productParamInteger.getCategoryID();
        int currentPage = productParamInteger.getCurrentPage();
        int pageSize = productParamInteger.getPageSize();
        //2.请求条件封装
        QueryWrapper<Product> productQueryWrapper = new QueryWrapper<>();
        if (categoryID != null && categoryID.size() > 0){
            productQueryWrapper.in("category_id",categoryID);
        }
        IPage<Product> page = new Page<>(currentPage,pageSize);
        //3.数据查询
        IPage<Product> iPage = productMapper.selectPage(page, productQueryWrapper);
        //4.结果封装
        List<Product> productList = iPage.getRecords();
        long total = iPage.getTotal();

        R ok = R.ok(null, productList, total);

        log.info("ProductServiceImpl.byCategory业务结束，结果:{}",ok);
        return ok;
    }

    /**
     * 全部商品查询,可以进行类别集合数据查询业务复用
     *
     * @param productParamInteger
     * @return
     */
    @Cacheable(value = "list.product",key ="#productParamInteger.currentPage+" +
                    "'-'+#productParamInteger.pageSize")
    @Override
    public Object all(ProductParamInteger productParamInteger) {

        return byCategory(productParamInteger);
    }

    /**
     * 查询商品详情
     *
     * @param productID 商品id
     * @return
     */
    @Override
    @Cacheable(value = "product",key = "#productID")
    public Object detail(Integer productID) {

        Product product = productMapper.selectById(productID);

        R ok = R.ok(product);

        log.info("ProductServiceImpl.detail业务结束，结果:{}",ok);

        return ok;
    }

    /**
     * 查询商品图片
     *
     * @param productID
     * @return
     */
    @Cacheable(value = "picture",key = "#productID")
    @Override
    public Object pictures(Integer productID) {

        //参数封装
        QueryWrapper<Picture> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("product_id",productID);
        //数据库查询
        List<Picture> pictureList = pictureMapper.selectList(queryWrapper);
        //结果封装
        R r = R.ok(pictureList);

        log.info("ProductServiceImpl.pictures业务结束，结果:{}",r);

        return r;
    }

    /**
     * 查询全部商品信息
     *
     * @return
     */
    @Override
    public List<Product> list() {

        List<Product> products = productMapper.selectList(null);

        return products;
    }

    /**
     * 关键字商品搜索
     *
     * @param productParamsSearch
     * @return
     */
    @Cacheable(value = "list.product",key = "#productParamsSearch.search+'-'+#productParamsSearch.pageSize+'-'+#productParamsSearch.currentPage")
    @Override
    public Object search(ProductParamsSearch productParamsSearch) {

        R r = searchClient.search(productParamsSearch);

        log.info("ProductServiceImpl.search业务结束，结果:{}",r);
        return r;
    }



    /**
     * 查询商品集合
     * @param productIdsParam
     * @return
     */
    @Cacheable(value = "list.product",key = "#productIdsParam.productIds")
    @Override
    public List<Product> ids(ProductIdsParam productIdsParam) {

        List<Integer> productIds = productIdsParam.getProductIds();

        QueryWrapper<Product> queryWrapper =
                                        new QueryWrapper<>();
        queryWrapper.in("product_id",productIds);

        List<Product> productList = productMapper.selectList(queryWrapper);

        return productList;
    }

    /**
     * 修改商品库存
     *
     * @param productNumberParams
     */
    @Transactional
    @CacheEvict(value = {"list.product", "product"}, allEntries = true)
    @Override
    public void batchNumber(List<ProductNumberParam> productNumberParams) {

        //将productNumberParams转成map
        //使用id作为key, item做值, 比较相邻的两次key,如果相同,去掉重读!
        Map<Integer, ProductNumberParam> productNumberParamMap = productNumberParams.stream()
                .collect(Collectors.toMap(ProductNumberParam::getProductId, v -> v, (first, second) -> {
                    first.setProductNum(first.getProductNum() + second.getProductNum());
                    return first;
                }));

        //封装商品集合
        Set<Integer> productIds = productNumberParamMap.keySet();

        //查询
        List<Product> productList = baseMapper.selectBatchIds(productIds);
        //修改

        for (Product product : productList) {
            //设置新库存
            product.setProductNum(product.getProductNum() -
                    productNumberParamMap.get(product.getProductId()).getProductNum());
            //设置销售量
            product.setProductSales(product.getProductSales() +
                    productNumberParamMap.get(product.getProductId()).getProductNum());
        }

        //批量数据更新
        this.updateBatchById(productList);
    }

    /**
     * 原子预扣库存：逐商品执行带库存条件的 UPDATE；任一商品库存不足则抛异常回滚全部扣减。
     * 注意：异常不在此处吞掉，必须让事务代理感知到回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = {"list.product", "product"}, allEntries = true)
    @Override
    public R reserveStock(List<ProductNumberParam> productNumberParams) {
        Map<Integer, Integer> quantities = normalizeStockParams(productNumberParams);
        for (Map.Entry<Integer, Integer> entry : quantities.entrySet()) {
            int updated = baseMapper.deductStock(entry.getKey(), entry.getValue());
            if (updated == 0) {
                throw new IllegalStateException("库存不足或商品不存在, productId=" + entry.getKey());
            }
        }
        return R.ok("库存预扣成功");
    }

    /**
     * 释放预扣库存：订单取消/超时未支付时调用。
     */
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = {"list.product", "product"}, allEntries = true)
    @Override
    public R releaseStock(List<ProductNumberParam> productNumberParams) {
        Map<Integer, Integer> quantities = normalizeStockParams(productNumberParams);
        for (Map.Entry<Integer, Integer> entry : quantities.entrySet()) {
            int updated = baseMapper.releaseStock(entry.getKey(), entry.getValue());
            if (updated == 0) {
                throw new IllegalStateException("库存回补失败, productId=" + entry.getKey());
            }
        }
        return R.ok("库存回补成功");
    }

    private Map<Integer, Integer> normalizeStockParams(List<ProductNumberParam> params) {
        if (params == null || params.isEmpty()) {
            throw new IllegalArgumentException("商品参数不能为空");
        }
        if (params.size() > 200) {
            throw new IllegalArgumentException("单次商品种类过多");
        }
        Map<Integer, Integer> quantities = new LinkedHashMap<>();
        for (ProductNumberParam param : params) {
            if (param == null || param.getProductId() == null || param.getProductNum() == null
                    || param.getProductNum() <= 0) {
                throw new IllegalArgumentException("商品参数非法");
            }
            int merged = quantities.getOrDefault(param.getProductId(), 0) + param.getProductNum();
            if (merged > 100000) {
                throw new IllegalArgumentException("购买数量过大");
            }
            quantities.put(param.getProductId(), merged);
        }
        return quantities;
    }

    /**
     * 类别对应商品数量
     *
     * @param categoryId
     * @return
     */
    @Override
    public Long categoryCount(Integer categoryId) {

        QueryWrapper<Product> queryWrapper  =
                new QueryWrapper<>();

        queryWrapper.eq("category_id",categoryId);

        Long count = productMapper.selectCount(queryWrapper);

        log.info("ProductServiceImpl.categoryCount业务结束，结果:{}",count);
        return count;
    }

    /**
     * 保存商品信息
     *   1.保存商品信息
     *   2.保存商品图片信息
     *   3.发送消息,es库进行插入
     * @param productSaveParam
     * @return
     */
    @CacheEvict(value = {"list.product", "product"}, allEntries = true)
    @Override
    public R save(ProductSaveParam productSaveParam) {

        Product product = new Product();
        //参数赋值
        BeanUtils.copyProperties(productSaveParam,product);

        //进行Picture对象封装
        String pictures = productSaveParam.getPictures();

        //商品数据保存
        int rows = productMapper.insert(product);

        if (rows == 0){
            return R.fail("商品保存失败!");
        }

        //保存成功,进行发送消息,product插入到es库中
        rabbitTemplate.convertAndSend("topic.ex","insert.product",product);

        if (!StringUtils.isEmpty(pictures)){
            //$ + - * | / ？^符号在正则表达示中有相应的不同意义。
            //一般来讲只需要加[]、或是\\即可
            String[] pics = pictures.split("\\+");
            for (String pic : pics) {
                Picture picture = new Picture();
                picture.setIntro(null);
                picture.setProductId(product.getProductId());
                picture.setProductPicture(pic);
                //因为没有复用业务,无法使用mybatis-plus批量插入
                pictureMapper.insert(picture);
            }
        }

        return R.ok("商品数据保存成功!");
    }

    /**
     * 商品数据进行更新
     *   1.更新数据
     *   2.通知es服务,进行更新数据
     * @param product
     * @return
     */
    @CacheEvict(value = {"list.product", "product"}, allEntries = true)
    @Override
    public R update(Product product) {

        if (product == null || product.getProductId() == null) {
            return R.fail("商品数据更新失败!");
        }
        int rows = baseMapper.updateById(product);

        if (rows == 0){
            return R.fail("商品数据更新失败!");
        }
        //es更新就是插入覆盖即可~
        rabbitTemplate.convertAndSend("topic.ex",
                "insert.product",product);

        return R.ok("商品数据更新成功!");
    }

    /**
     * 移除商品信息
     * 1.检查购物车是否存在  存在 不删除
     * 2.检查账单是否存在    存在 不删除
     * 3.删除商品数据 和 删除商品对应的图片详情
     * 3.检查收藏夹是否存在  删除 收藏夹商品
     * 4.通知es搜索服务删除
     * @param productId
     * @return
     */
    @Transactional
    @CacheEvict(value = {"list.product", "product"}, allEntries = true)
    @Override
    public R remove(Integer productId) {

        //1.检查购物车是否存在
        R r = cartClient.checkProduct(productId);

        if ("004".equals(r.getCode())){
            log.info("ProductServiceImpl.remove结束,{}",r.getMsg());
            return r;
        }

        //2.简单账单是否存在
        R or = orderClient.checkProduct(productId);
        if ("004".equals(or.getCode())){
            log.info("ProductServiceImpl.remove结束,{}",or.getMsg());
            return or;
        }

        //删除商品图片详情
        QueryWrapper<Picture> wrapper = new QueryWrapper<>();
        wrapper.eq("product_id",productId);
        pictureMapper.delete(wrapper);
        //删除收藏中的商品
        collectClient.removeByPID(productId);

        //3.删除商品数据 和 删除商品对应的图片数据
        int rows = productMapper.deleteById(productId);

        if (rows == 0 ){
            log.info("ProductServiceImpl.remove业务结束，结果:{}","商品删除失败!");
            return R.fail("商品删除失败!");
        }


        //删除es缓存中对应商品的数据
        rabbitTemplate.convertAndSend("topic.ex","delete.product",productId);


        R ok = R.ok("商品数据删除成功!");
        log.info("ProductServiceImpl.remove业务结束，结果:{}",ok);
        return ok;
    }

    // ------------------------------------------------------------------ 商品评价
    @Override
    public Object reviewList(Integer productId, int currentPage, int pageSize) {
        if (productId == null) {
            return R.fail("商品ID不能为空");
        }
        int page = Math.max(currentPage, 1);
        int size = Math.min(Math.max(pageSize, 1), 50);
        Page<ProductReview> p = new Page<>(page, size);
        IPage<ProductReview> result = productReviewMapper.selectPage(p, new QueryWrapper<ProductReview>()
                .eq("product_id", productId)
                .orderByDesc("created_at").orderByDesc("review_id"));
        Long total = result.getTotal();
        Double avg = productReviewMapper.avgRating(productId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", result.getRecords());
        data.put("total", total);
        data.put("count", total);
        data.put("avg_rating", avg == null ? 0.0 : Math.round(avg * 10) / 10.0);
        data.put("current_page", page);
        data.put("page_size", size);
        return R.ok("查询成功", data, total);
    }

    @Override
    public Object reviewAdd(Integer productId, Integer rating, String content) {
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        if (productId == null) {
            return R.fail("商品ID不能为空");
        }
        if (rating == null || rating < 1 || rating > 5) {
            return R.fail("评分需在 1~5 星之间");
        }
        String trimmed = content == null ? "" : content.trim();
        if (trimmed.length() < 5) {
            return R.fail("评价内容至少 5 个字");
        }
        if (trimmed.length() > 500) {
            return R.fail("评价内容请控制在 500 字以内");
        }
        Product product = productMapper.selectById(productId);
        if (product == null) {
            return R.fail("商品不存在");
        }
        Long exists = productReviewMapper.selectCount(new QueryWrapper<ProductReview>()
                .eq("product_id", productId).eq("user_id", userId));
        if (exists != null && exists > 0) {
            return R.fail("您已经评价过该商品");
        }
        Map<String, Object> query = new HashMap<>();
        query.put("productID", productId);
        boolean eligible = false;
        Long paidOrderId = null;
        try {
            R check = orderClient.reviewEligible(query);
            if (check != null && R.SUCCESS_CODE.equals(check.getCode()) && check.getData() instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) check.getData();
                eligible = Boolean.TRUE.equals(map.get("eligible"));
                Object oid = map.get("order_id");
                if (oid instanceof Number) {
                    paidOrderId = ((Number) oid).longValue();
                } else if (oid != null) {
                    try {
                        paidOrderId = Long.parseLong(String.valueOf(oid));
                    } catch (NumberFormatException ignore) {
                        // 忽略无法解析的订单号，仅作展示关联
                    }
                }
            }
        } catch (Exception e) {
            log.error("评价资格校验调用订单服务失败 productId={} userId={}", productId, userId, e);
            return R.fail("暂时无法校验购买记录，请稍后再试");
        }
        if (!eligible) {
            return R.fail("仅购买并支付成功的用户可以评价该商品");
        }
        ProductReview review = new ProductReview();
        review.setProductId(productId);
        review.setUserId(userId);
        review.setUserName(AuthContext.username());
        review.setOrderId(paidOrderId);
        review.setRating(rating);
        review.setContent(trimmed);
        review.setCreatedAt(new Date());
        try {
            productReviewMapper.insert(review);
        } catch (DuplicateKeyException e) {
            return R.fail("您已经评价过该商品");
        }
        log.info("新增商品评价 productId={} userId={} rating={}", productId, userId, rating);
        return R.ok("评价成功");
    }
}
