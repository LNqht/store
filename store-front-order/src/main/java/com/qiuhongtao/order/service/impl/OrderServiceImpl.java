package com.qiuhongtao.order.service.impl;

import com.alibaba.fastjson.JSONObject;
import com.alipay.api.AlipayClient;
import com.alipay.api.internal.util.AlipaySignature;
import com.alipay.api.domain.AlipayTradeQueryModel;
import com.alipay.api.domain.AlipayTradeRefundModel;
import com.alipay.api.request.AlipayTradePagePayRequest;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.request.AlipayTradeRefundRequest;
import com.alipay.api.response.AlipayTradePagePayResponse;
import com.alipay.api.response.AlipayTradeQueryResponse;
import com.alipay.api.response.AlipayTradeRefundResponse;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.qiuhongtao.clients.ProductClient;
import com.qiuhongtao.order.mapper.OrderMapper;
import com.qiuhongtao.order.mapper.OrderPaymentMapper;
import com.qiuhongtao.order.mapper.OrderRefundMapper;
import com.qiuhongtao.order.pojo.OrderPayment;
import com.qiuhongtao.order.pojo.OrderRefund;
import com.qiuhongtao.order.service.OrderService;
import com.qiuhongtao.param.CartClearParam;
import com.qiuhongtao.param.OrderParam;
import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.param.ProductIdsParam;
import com.qiuhongtao.param.ProductNumberParam;
import com.qiuhongtao.pojo.Order;
import com.qiuhongtao.pojo.Product;
import com.qiuhongtao.utils.R;
import com.qiuhongtao.vo.AdminOrderVo;
import com.qiuhongtao.vo.CartVo;
import com.qiuhongtao.vo.OrderVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Slf4j
@Service
public class OrderServiceImpl extends ServiceImpl<OrderMapper, Order> implements OrderService {

    @Autowired
    private ProductClient productClient;

    @Autowired
    private AlipayClient alipayClient;

    @Autowired
    private Environment config;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private OrderPaymentMapper orderPaymentMapper;

    @Autowired
    private OrderRefundMapper orderRefundMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${order.timeout-minutes:15}")
    private int timeoutMinutes;

    private final AtomicLong orderSequence = new AtomicLong();

    /**
     * 下单主流程：
     * 1) 以 userId + request_id 幂等
     * 2) 只使用前端的 productID/num，价格与总价全部从商品服务重新读取并用 BigDecimal 计算
     * 3) 同步原子预扣库存（product-service 条件 UPDATE，成功后订单才落库）
     * 4) 本地事务保存订单行 + 支付主记录
     * 5) 生成支付宝支付表单；后续支付结果由 /order/alipay/notify 异步通知确认
     * 6) 事务提交后再发 MQ 清空购物车
     */
    @Override
    public R save(OrderParam orderParam, Integer userId) {
        if (userId == null) {
            return R.NO_LOGIN();
        }
        if (orderParam == null || orderParam.getProducts() == null || orderParam.getProducts().isEmpty()) {
            return R.fail("订单商品不能为空");
        }
        if (orderParam.getProducts().size() > 100) {
            return R.fail("单笔订单商品种类过多");
        }
        String requestId = orderParam.getRequestId() == null ? "" : orderParam.getRequestId().trim();
        if (requestId.isEmpty() || requestId.length() > 64) {
            return R.fail("缺少或非法的 request_id（请前端为每次提交生成唯一 UUID）");
        }
        if (isBlank(config.getProperty("alipay.app-id")) || isBlank(config.getProperty("alipay.merchant-private-key"))) {
            log.error("支付宝配置缺失，请检查 ALIPAY_APP_ID / ALIPAY_MERCHANT_PRIVATE_KEY");
            return R.fail("支付服务未配置，暂时无法下单");
        }

        // 1. 幂等：同一用户同一 request_id 直接返回已有订单
        OrderPayment existing = findPaymentByUserRequest(userId, requestId);
        if (existing != null) {
            return resumeExistingPayment(existing);
        }

        // 2. 聚合商品与数量（仅信任 productID 与 num；价格/总价/userId 均不可信）
        Map<Integer, Integer> quantities = new LinkedHashMap<>();
        for (CartVo cartVo : orderParam.getProducts()) {
            if (cartVo == null || cartVo.getProductID() == null) {
                return R.fail("商品参数非法");
            }
            int num = cartVo.getNum() == null ? 0 : cartVo.getNum();
            if (num <= 0 || num > 10000) {
                return R.fail("购买数量非法");
            }
            int merged = quantities.getOrDefault(cartVo.getProductID(), 0) + num;
            if (merged > 10000) {
                return R.fail("购买数量过大");
            }
            quantities.put(cartVo.getProductID(), merged);
        }
        List<Integer> productIds = new ArrayList<>(quantities.keySet());
        ProductIdsParam idsParam = new ProductIdsParam();
        idsParam.setProductIds(productIds);
        List<Product> products;
        try {
            products = productClient.ids(idsParam);
        } catch (Exception e) {
            log.error("调用商品服务查询商品失败", e);
            return R.fail("商品服务暂时不可用，请稍后再试");
        }
        if (products == null || products.size() != productIds.size()) {
            return R.fail("部分商品不存在或已下架");
        }
        Map<Integer, Product> productMap = new HashMap<>();
        for (Product product : products) {
            productMap.put(product.getProductId(), product);
        }

        long orderId = nextOrderId();
        long now = System.currentTimeMillis();
        BigDecimal totalAmount = BigDecimal.ZERO;
        List<Order> orderList = new ArrayList<>();
        List<ProductNumberParam> stockParams = new ArrayList<>();
        for (Map.Entry<Integer, Integer> entry : quantities.entrySet()) {
            Product product = productMap.get(entry.getKey());
            if (product == null) {
                return R.fail("部分商品不存在或已下架");
            }
            if (product.getProductSellingPrice() == null || product.getProductSellingPrice() <= 0) {
                return R.fail("商品价格异常：" + product.getProductName());
            }
            int num = entry.getValue();
            if (num > product.getProductNum()) {
                return R.fail("商品库存不足：" + product.getProductName());
            }
            BigDecimal unitPrice = BigDecimal.valueOf(product.getProductSellingPrice()).setScale(2, RoundingMode.HALF_UP);
            totalAmount = totalAmount.add(unitPrice.multiply(BigDecimal.valueOf(num))).setScale(2, RoundingMode.HALF_UP);

            Order order = new Order();
            order.setOrderId(orderId);
            order.setUserId(userId);
            order.setOrderTime(now);
            order.setProductId(product.getProductId());
            order.setProductNum(num);
            order.setProductPrice(unitPrice.doubleValue());
            orderList.add(order);

            ProductNumberParam stockParam = new ProductNumberParam();
            stockParam.setProductId(product.getProductId());
            stockParam.setProductNum(num);
            stockParams.add(stockParam);
        }
        if (totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return R.fail("订单金额异常");
        }

        // 3. 同步原子预扣库存（商品服务内部事务；任一商品不足则全部回滚）
        R reserveResult;
        try {
            reserveResult = productClient.reserve(stockParams);
        } catch (Exception e) {
            log.error("调用库存预扣接口异常 orderId={}", orderId, e);
            return R.fail("库存服务暂时不可用，请稍后再试");
        }
        if (reserveResult == null || !R.SUCCESS_CODE.equals(reserveResult.getCode())) {
            String msg = reserveResult == null ? "库存不足" : reserveResult.getMsg();
            return R.fail(msg == null ? "库存不足" : msg);
        }

        // 4. 本地事务写 orders + order_payment
        OrderPayment payment = new OrderPayment();
        payment.setOrderId(orderId);
        payment.setUserId(userId);
        payment.setTotalAmount(totalAmount);
        payment.setStatus(OrderPayment.STATUS_PENDING);
        payment.setIdempotencyKey(requestId);
        payment.setStockReleased(0);
        payment.setCreatedAt(new Date(now));
        try {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.execute(status -> {
                OrderServiceImpl.this.saveBatch(orderList);
                orderPaymentMapper.insert(payment);
                return null;
            });
        } catch (DuplicateKeyException duplicate) {
            // 极端并发：同一 request_id 请求同时到达，另一个请求已经创建订单。释放本次预扣并返回已存在订单。
            safeReleaseStock(stockParams);
            OrderPayment concurrent = findPaymentByUserRequest(userId, requestId);
            if (concurrent != null) {
                return resumeExistingPayment(concurrent);
            }
            log.warn("创建订单主键冲突且未找到已存在订单 orderId={}", orderId);
            return R.fail("重复提交，请稍后查询订单状态");
        } catch (Exception e) {
            log.error("保存订单失败 orderId={}", orderId, e);
            safeReleaseStock(stockParams);
            return R.fail("下单失败，请稍后重试");
        }

        // 5. 生成支付宝表单
        String payForm;
        try {
            payForm = createAlipayPagePayForm(orderId, totalAmount);
        } catch (Exception e) {
            log.error("生成支付宝支付表单失败 orderId={}", orderId, e);
            cancelAndReleaseOrder(orderId);
            return R.fail("创建支付失败，订单已取消");
        }

        // 6. 事务提交后再异步清空购物车（仅当前用户、当前商品）
        try {
            rabbitTemplate.convertAndSend("topic.ex", "clear.cart.v2", new CartClearParam(userId, productIds));
        } catch (Exception e) {
            log.warn("清空购物车消息发送失败 userId={} orderId={}", userId, orderId, e);
        }

        if (isBlank(config.getProperty("alipay.notify-url"))) {
            log.warn("ALIPAY_NOTIFY_URL 未配置，支付结果将无法异步确认，请配置公网可达的回调地址");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", orderId);
        data.put("total_amount", totalAmount);
        data.put("pay_status", OrderPayment.STATUS_PENDING);
        data.put("pay_form", payForm);
        return R.ok("下单成功，请尽快完成支付", data);
    }

    /**
     * 幂等命中已有订单：按当前支付状态返回同一结果（PENDING 时重新生成支付宝表单）
     */
    private R resumeExistingPayment(OrderPayment existing) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", existing.getOrderId());
        data.put("total_amount", existing.getTotalAmount());
        data.put("pay_status", existing.getStatus());
        if (OrderPayment.STATUS_PENDING.equals(existing.getStatus())) {
            try {
                data.put("pay_form", createAlipayPagePayForm(existing.getOrderId(), existing.getTotalAmount()));
            } catch (Exception e) {
                log.error("重建支付宝支付表单失败 orderId={}", existing.getOrderId(), e);
                return R.fail("支付表单生成失败，请稍后重试");
            }
            return R.ok("订单待支付，已重新生成支付表单（未重复下单）", data);
        }
        if (OrderPayment.STATUS_PAID.equals(existing.getStatus())) {
            return R.ok("该订单已支付", data);
        }
        return R.fail("该请求对应的订单已取消，请使用新的 request_id 重新下单", data);
    }

    protected String createAlipayPagePayForm(long orderId, BigDecimal totalAmount) throws Exception {
        AlipayTradePagePayRequest request = new AlipayTradePagePayRequest();
        String returnUrl = config.getProperty("alipay.return-url");
        String notifyUrl = config.getProperty("alipay.notify-url");
        if (!isBlank(returnUrl)) {
            request.setReturnUrl(returnUrl);
        }
        if (!isBlank(notifyUrl)) {
            request.setNotifyUrl(notifyUrl);
        }
        JSONObject bizContent = new JSONObject();
        bizContent.put("out_trade_no", String.valueOf(orderId));
        bizContent.put("total_amount", totalAmount.toPlainString());
        bizContent.put("subject", "商城订单-" + orderId);
        bizContent.put("product_code", "FAST_INSTANT_TRADE_PAY");
        request.setBizContent(bizContent.toString());
        AlipayTradePagePayResponse response = alipayClient.pageExecute(request, "POST");
        if (!response.isSuccess()) {
            throw new IllegalStateException("支付宝下单失败: " + response.getSubMsg());
        }
        return response.getBody();
    }

    private OrderPayment findPaymentByUserRequest(Integer userId, String requestId) {
        return orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>()
                .eq("user_id", userId)
                .eq("idempotency_key", requestId));
    }

    private long nextOrderId() {
        long millis = System.currentTimeMillis();
        long seq = orderSequence.getAndIncrement() % 1000L;
        return millis * 1000L + seq;
    }

    private void safeReleaseStock(List<ProductNumberParam> stockParams) {
        try {
            R result = productClient.release(stockParams);
            if (result == null || !R.SUCCESS_CODE.equals(result.getCode())) {
                log.error("补偿释放库存失败 result={}", result == null ? "null" : result.getMsg());
            }
        } catch (Exception e) {
            log.error("补偿释放库存异常，请人工对账", e);
        }
    }

    protected int cancelPending(long orderId) {
        UpdateWrapper<OrderPayment> wrapper = new UpdateWrapper<>();
        wrapper.eq("order_id", orderId)
                .eq("status", OrderPayment.STATUS_PENDING)
                .set("status", OrderPayment.STATUS_CANCELLED)
                .set("closed_at", new Date());
        return orderPaymentMapper.update(null, wrapper);
    }

    private void cancelAndReleaseOrder(long orderId) {
        try {
            if (cancelPending(orderId) <= 0) {
                return;
            }
            OrderPayment payment = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>().eq("order_id", orderId));
            if (payment != null) {
                payment.setStatus(OrderPayment.STATUS_CANCELLED);
                releaseStockForCancelled(payment);
            }
        } catch (Exception e) {
            log.error("取消订单并回补库存失败 orderId={}", orderId, e);
        }
    }

    /**
     * 释放已取消订单的库存。
     * 用 stock_released 做占位（0->2 抢占、成功 2->1、失败 2->0），避免多实例/定时任务并发重复回补。
     */
    protected void releaseStockForCancelled(OrderPayment payment) {
        if (payment.getStockReleased() != null && payment.getStockReleased() == 1) {
            return;
        }
        long orderId = payment.getOrderId();
        UpdateWrapper<OrderPayment> claimWrapper = new UpdateWrapper<>();
        claimWrapper.eq("order_id", orderId)
                .eq("stock_released", 0)
                .set("stock_released", 2);
        int claimed = orderPaymentMapper.update(null, claimWrapper);
        if (claimed == 0) {
            // 已被其他线程/实例抢占或已回补
            return;
        }
        List<Order> orders = this.list(new QueryWrapper<Order>().eq("order_id", orderId));
        if (orders == null || orders.isEmpty()) {
            markStockReleased(orderId);
            return;
        }
        Map<Integer, Integer> totals = new LinkedHashMap<>();
        for (Order order : orders) {
            totals.merge(order.getProductId(), order.getProductNum(), Integer::sum);
        }
        List<ProductNumberParam> params = new ArrayList<>();
        for (Map.Entry<Integer, Integer> entry : totals.entrySet()) {
            ProductNumberParam param = new ProductNumberParam();
            param.setProductId(entry.getKey());
            param.setProductNum(entry.getValue());
            params.add(param);
        }
        R result;
        try {
            result = productClient.release(params);
        } catch (Exception e) {
            unclaimStockRelease(orderId);
            throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e);
        }
        if (result != null && R.SUCCESS_CODE.equals(result.getCode())) {
            try {
                markStockReleased(orderId);
                log.info("订单取消，库存已回补 orderId={}", orderId);
            } catch (Exception e) {
                // 库存已经回补成功；绝不能把占位释放，否则重试会重复加库存。保留占位并打错误日志，等待人工核对。
                log.error("库存已回补但 stock_released 标记更新失败，请人工核对 orderId={}", orderId, e);
            }
        } else {
            unclaimStockRelease(orderId);
            log.error("订单取消后回补库存失败，待定时任务重试 orderId={} result={}",
                    orderId, result == null ? "null" : result.getMsg());
        }
    }

    private void markStockReleased(long orderId) {
        UpdateWrapper<OrderPayment> wrapper = new UpdateWrapper<>();
        wrapper.eq("order_id", orderId)
                .eq("stock_released", 2)
                .set("stock_released", 1);
        orderPaymentMapper.update(null, wrapper);
    }

    private void unclaimStockRelease(long orderId) {
        UpdateWrapper<OrderPayment> wrapper = new UpdateWrapper<>();
        wrapper.eq("order_id", orderId)
                .eq("stock_released", 2)
                .set("stock_released", 0);
        orderPaymentMapper.update(null, wrapper);
    }

    /**
     * 待支付订单重新生成支付表单：
     * 1) 只能操作自己的订单；2) 已支付/已取消给出明确提示；3) 超过支付时限则拒绝（由定时任务关单释放库存）；
     * 4) 未超时的 PENDING 订单重新向支付宝申请表单，不重复扣库存、不新建订单。
     */
    @Override
    public R repay(Long orderId, Integer userId) {
        if (orderId == null || userId == null) {
            return R.NO_LOGIN();
        }
        OrderPayment payment = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>()
                .eq("order_id", orderId)
                .eq("user_id", userId));
        if (payment == null) {
            return R.fail("订单不存在");
        }
        if (OrderPayment.STATUS_PAID.equals(payment.getStatus())) {
            return R.fail("该订单已支付，无需重复支付");
        }
        if (!OrderPayment.STATUS_PENDING.equals(payment.getStatus())) {
            return R.fail("该订单已取消，请重新下单");
        }
        int minutes = timeoutMinutes > 0 ? timeoutMinutes : 15;
        if (payment.getCreatedAt() != null
                && System.currentTimeMillis() - payment.getCreatedAt().getTime() > minutes * 60_000L) {
            return R.fail("订单已超过支付时限，请重新下单");
        }
        String payForm;
        try {
            payForm = createAlipayPagePayForm(orderId, payment.getTotalAmount());
        } catch (Exception e) {
            log.error("重新生成支付宝支付表单失败 orderId={}", orderId, e);
            return R.fail("支付表单生成失败，请稍后重试");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", orderId);
        data.put("total_amount", payment.getTotalAmount());
        data.put("pay_status", payment.getStatus());
        data.put("pay_form", payForm);
        return R.ok("支付表单已生成", data);
    }

    /**
     * 用户主动取消待支付订单：
     * 1) 只能取消自己的订单；2) 已支付拒绝（需走人工退款）；3) 已取消按幂等成功返回；
     * 4) 用 status=PENDING 条件更新抢占 PENDING -> CANCELLED（与支付回调/超时任务并发安全）；
     * 5) 抢占成功后调用 product-service releaseStock 回补库存，失败由 stock_released 机制留待定时任务补偿。
     */
    @Override
    public R cancel(Long orderId, Integer userId) {
        if (orderId == null || userId == null) {
            return R.NO_LOGIN();
        }
        OrderPayment payment = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>()
                .eq("order_id", orderId)
                .eq("user_id", userId));
        if (payment == null) {
            return R.fail("订单不存在");
        }
        if (OrderPayment.STATUS_CANCELLED.equals(payment.getStatus())) {
            return R.ok("订单已取消");
        }
        if (OrderPayment.STATUS_PAID.equals(payment.getStatus())) {
            return R.fail("订单已支付，暂不支持自助取消，请联系客服处理");
        }
        if (OrderPayment.STATUS_REFUNDED.equals(payment.getStatus())) {
            return R.fail("订单已退款，无法取消");
        }
        if (!OrderPayment.STATUS_PENDING.equals(payment.getStatus())) {
            return R.fail("当前订单状态不可取消");
        }
        int updated = cancelPending(orderId);
        if (updated <= 0) {
            // 并发：支付回调或超时任务已先行改变状态，重新查询后给出准确结果
            OrderPayment latest = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>().eq("order_id", orderId));
            if (latest != null && OrderPayment.STATUS_CANCELLED.equals(latest.getStatus())) {
                return R.ok("订单已取消");
            }
            if (latest != null && OrderPayment.STATUS_PAID.equals(latest.getStatus())) {
                return R.fail("订单已支付，暂不支持自助取消，请联系客服处理");
            }
            return R.fail("取消失败，请稍后重试");
        }
        payment.setStatus(OrderPayment.STATUS_CANCELLED);
        payment.setClosedAt(new Date());
        try {
            releaseStockForCancelled(payment);
        } catch (Exception e) {
            log.error("用户取消订单后回补库存异常，等待定时任务补偿 orderId={}", orderId, e);
        }
        log.info("用户主动取消订单成功 orderId={} userId={}", orderId, userId);
        return R.ok("订单已取消");
    }

    /**
     * 用户提交售后/退款申请：仅本人、仅已支付订单；每单保留一条申请，被拒后可修改原因重新提交。
     * 注意：审核通过只代表同意退款，实际资金退款由人工在支付宝商户后台完成。
     */
    @Override
    public R applyRefund(Long orderId, String reason, Integer userId) {
        if (orderId == null || userId == null) {
            return R.NO_LOGIN();
        }
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < 2) {
            return R.fail("请填写售后原因（至少 2 个字）");
        }
        if (trimmed.length() > 200) {
            return R.fail("售后原因请控制在 200 字以内");
        }
        OrderPayment payment = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>()
                .eq("order_id", orderId).eq("user_id", userId));
        if (payment == null) {
            return R.fail("订单不存在");
        }
        if (OrderPayment.STATUS_PENDING.equals(payment.getStatus())) {
            return R.fail("订单尚未支付，无需申请售后；待支付订单可直接取消");
        }
        if (!OrderPayment.STATUS_PAID.equals(payment.getStatus())) {
            return R.fail("仅已支付订单可申请售后");
        }
        OrderRefund existing = orderRefundMapper.selectOne(new QueryWrapper<OrderRefund>().eq("order_id", orderId));
        Date now = new Date();
        if (existing != null) {
            if (OrderRefund.STATUS_APPLIED.equals(existing.getStatus())) {
                return R.fail("该订单已提交售后申请，正在处理中");
            }
            if (OrderRefund.STATUS_APPROVED.equals(existing.getStatus())) {
                return R.fail("该订单售后已处理完成，不能重复申请");
            }
            UpdateWrapper<OrderRefund> uw = new UpdateWrapper<>();
            uw.eq("refund_id", existing.getRefundId())
                    .eq("status", OrderRefund.STATUS_REJECTED)
                    .set("reason", trimmed)
                    .set("status", OrderRefund.STATUS_APPLIED)
                    .set("admin_remark", null)
                    .set("audited_at", null)
                    .set("created_at", now);
            int updated = orderRefundMapper.update(null, uw);
            if (updated <= 0) {
                return R.fail("售后申请状态已变化，请刷新后重试");
            }
            log.info("用户重新提交售后申请 orderId={} userId={} refundId={}", orderId, userId, existing.getRefundId());
            return R.ok("售后申请已重新提交，客服将尽快处理");
        }
        OrderRefund refund = new OrderRefund();
        refund.setOrderId(orderId);
        refund.setUserId(userId);
        refund.setReason(trimmed);
        refund.setAmount(payment.getTotalAmount());
        refund.setStatus(OrderRefund.STATUS_APPLIED);
        refund.setCreatedAt(now);
        try {
            orderRefundMapper.insert(refund);
        } catch (DuplicateKeyException e) {
            return R.fail("该订单已提交售后申请，正在处理中");
        }
        log.info("用户提交售后申请 orderId={} userId={} refundId={}", orderId, userId, refund.getRefundId());
        return R.ok("售后申请已提交，客服将在 1-3 个工作日内处理");
    }

    @Override
    public R listRefunds(Integer userId) {
        if (userId == null) {
            return R.NO_LOGIN();
        }
        List<OrderRefund> list = orderRefundMapper.selectList(new QueryWrapper<OrderRefund>()
                .eq("user_id", userId)
                .orderByDesc("refund_id"));
        return R.ok(list);
    }

    @Override
    public R adminRefundList(PageParam pageParam) {
        int currentPage = Math.max(pageParam.getCurrentPage(), 1);
        int pageSize = Math.min(Math.max(pageParam.getPageSize(), 1), 100);
        int offset = (currentPage - 1) * pageSize;
        // 该模块未启用 MyBatis-Plus 分页插件，这里显式 LIMIT/OFFSET + COUNT，行为与后台订单分页一致
        List<OrderRefund> records = orderRefundMapper.selectList(new QueryWrapper<OrderRefund>()
                .orderByDesc("refund_id")
                .last("LIMIT " + offset + ", " + pageSize));
        Long total = orderRefundMapper.selectCount(new QueryWrapper<OrderRefund>());
        return R.ok("查询成功", records, total == null ? 0L : total);
    }

    /**
     * 审核售后申请：
     * - 拒绝：APPLIED -> REJECTED（仅改状态，不动资金）；
     * - 通过：先调用支付宝 alipay.trade.refund 原路退款（out_request_no=RF+refundId 幂等），
     *   支付宝受理成功后才把售后单置为 APPROVED、把订单支付状态由 PAID 改为 REFUNDED；
     *   支付宝失败时售后单保持 APPLIED，可修正后重试（不会误改状态）。
     */
    @Override
    public R auditRefund(Long refundId, boolean approve, String remark) {
        if (refundId == null) {
            return R.fail("申请编号不能为空");
        }
        OrderRefund refund = orderRefundMapper.selectById(refundId);
        if (refund == null) {
            return R.fail("售后申请不存在");
        }
        if (!OrderRefund.STATUS_APPLIED.equals(refund.getStatus())) {
            return R.fail("该售后申请已处理，不能重复审核");
        }
        String remarkTrim = remark == null ? "" : remark.trim();
        if (remarkTrim.length() > 200) {
            remarkTrim = remarkTrim.substring(0, 200);
        }
        Date now = new Date();
        if (!approve) {
            UpdateWrapper<OrderRefund> uw = new UpdateWrapper<>();
            uw.eq("refund_id", refundId)
                    .eq("status", OrderRefund.STATUS_APPLIED)
                    .set("status", OrderRefund.STATUS_REJECTED)
                    .set("admin_remark", remarkTrim.isEmpty() ? null : remarkTrim)
                    .set("audited_at", now);
            int updated = orderRefundMapper.update(null, uw);
            if (updated <= 0) {
                return R.fail("该售后申请已处理，不能重复审核");
            }
            log.info("管理员拒绝售后申请 refundId={} orderId={}", refundId, refund.getOrderId());
            return R.ok("已拒绝退款申请");
        }
        // 同意退款：校验订单当前仍为已支付、且为全额退款
        OrderPayment payment = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>()
                .eq("order_id", refund.getOrderId()));
        if (payment == null) {
            return R.fail("订单不存在，无法退款");
        }
        if (!OrderPayment.STATUS_PAID.equals(payment.getStatus())) {
            return R.fail("订单当前状态不可退款（仅已支付订单可原路退款）");
        }
        if (refund.getAmount() == null || payment.getTotalAmount() == null
                || payment.getTotalAmount().compareTo(refund.getAmount()) != 0) {
            return R.fail("退款金额与订单实付金额不一致，仅支持全额原路退款");
        }
        String fundChange;
        try {
            fundChange = refundViaAlipay(refund, remarkTrim.isEmpty() ? "用户申请退款" : remarkTrim);
        } catch (IllegalStateException e) {
            // 支付宝业务失败（交易不存在/已全额退款/余额不足等）：不改状态，管理员可重试
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("调用支付宝退款接口异常 refundId={} orderId={}", refundId, refund.getOrderId(), e);
            return R.fail("调用支付宝退款接口异常，请稍后重试");
        }
        String tail = "Y".equalsIgnoreCase(fundChange)
                ? "支付宝原路退款成功（资金已退回买家原支付账户）"
                : "支付宝退款受理成功（fund_change=" + fundChange + "）";
        String autoRemark = remarkTrim.isEmpty() ? tail : remarkTrim + "；" + tail;
        if (autoRemark.length() > 250) {
            autoRemark = autoRemark.substring(0, 250);
        }
        UpdateWrapper<OrderRefund> uw = new UpdateWrapper<>();
        uw.eq("refund_id", refundId)
                .eq("status", OrderRefund.STATUS_APPLIED)
                .set("status", OrderRefund.STATUS_APPROVED)
                .set("admin_remark", autoRemark)
                .set("audited_at", now);
        int updated = orderRefundMapper.update(null, uw);
        if (updated <= 0) {
            // 支付宝已原路退款（幂等），只是售后单被并发改了状态，记录日志便于对账
            log.warn("支付宝已退款但售后单状态已被并发修改 refundId={}", refundId);
        }
        UpdateWrapper<OrderPayment> payUpdate = new UpdateWrapper<>();
        payUpdate.eq("order_id", refund.getOrderId())
                .eq("status", OrderPayment.STATUS_PAID)
                .set("status", OrderPayment.STATUS_REFUNDED);
        int payUpdated = orderPaymentMapper.update(null, payUpdate);
        log.info("管理员通过售后申请并完成原路退款 refundId={} orderId={} fundChange={} payUpdated={}",
                refundId, refund.getOrderId(), fundChange, payUpdated);
        return R.ok("已通过退款申请，支付宝已原路退款");
    }

    /**
     * 调用支付宝「电脑网站支付」原路退款接口（alipay.trade.refund）。
     * - out_trade_no 使用我方订单号（支付时即以此下单），支付宝据此找到原交易，退款原路退回买家支付账户（余额/银行卡）；
     * - out_request_no 固定为 "RF" + refundId：部分退款/重试场景下支付宝按退款请求号幂等，重复调用不会多退；
     * - 成功返回支付宝 fund_change（Y=资金发生变动），业务失败抛 IllegalStateException（消息可直接展示给管理员）。
     */
    protected String refundViaAlipay(OrderRefund refund, String reason) throws Exception {
        AlipayTradeRefundModel model = new AlipayTradeRefundModel();
        model.setOutTradeNo(String.valueOf(refund.getOrderId()));
        model.setRefundAmount(refund.getAmount().toPlainString());
        model.setRefundReason(reason);
        model.setOutRequestNo("RF" + refund.getRefundId());
        AlipayTradeRefundRequest request = new AlipayTradeRefundRequest();
        request.setBizModel(model);
        AlipayTradeRefundResponse response = alipayClient.execute(request);
        if (response == null) {
            throw new IllegalStateException("支付宝退款接口无响应，请稍后重试");
        }
        if (!response.isSuccess()) {
            String msg = response.getSubMsg() != null && !response.getSubMsg().isEmpty()
                    ? response.getSubMsg() : response.getMsg();
            log.warn("支付宝退款失败 refundId={} orderId={} code={} subCode={} msg={}",
                    refund.getRefundId(), refund.getOrderId(), response.getCode(), response.getSubCode(), msg);
            throw new IllegalStateException("支付宝退款失败：" + (msg == null ? "未知错误" : msg));
        }
        log.info("支付宝原路退款成功 refundId={} orderId={} tradeNo={} refundFee={} fundChange={} buyer={}",
                refund.getRefundId(), refund.getOrderId(), response.getTradeNo(), response.getRefundFee(),
                response.getFundChange(), response.getBuyerLogonId());
        return response.getFundChange() == null ? "" : response.getFundChange();
    }

    @Override
    public R reviewEligible(Integer productId, Integer userId) {
        Map<String, Object> data = new HashMap<>();
        data.put("eligible", false);
        if (productId == null || userId == null) {
            return R.ok(data);
        }
        List<Order> orders = this.list(new QueryWrapper<Order>()
                .eq("user_id", userId).eq("product_id", productId));
        if (orders == null || orders.isEmpty()) {
            return R.ok(data);
        }
        Set<Long> orderIds = new LinkedHashSet<>();
        for (Order o : orders) {
            orderIds.add(o.getOrderId());
        }
        OrderPayment paid = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>()
                .eq("user_id", userId)
                .eq("status", OrderPayment.STATUS_PAID)
                .in("order_id", orderIds)
                .orderByDesc("id")
                .last("LIMIT 1"));
        if (paid != null) {
            data.put("eligible", true);
            data.put("order_id", paid.getOrderId());
        }
        return R.ok(data);
    }

    /**
     * 主动查询支付宝交易（alipay.trade.query）兜底同步支付状态：
     * 与异步回调形成双保险——回调延迟/丢失时，用户从支付宝回跳订单页即可自动确认已支付。
     */
    @Override
    public R syncPayStatus(Long orderId, Integer userId) {
        if (orderId == null || userId == null) {
            return R.NO_LOGIN();
        }
        OrderPayment payment = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>()
                .eq("order_id", orderId).eq("user_id", userId));
        if (payment == null) {
            return R.fail("订单不存在");
        }
        Map<String, Object> data = new HashMap<>();
        data.put("order_id", orderId);
        data.put("total_amount", payment.getTotalAmount());
        data.put("pay_status", payment.getStatus());
        data.put("synced", false);
        if (!OrderPayment.STATUS_PENDING.equals(payment.getStatus())) {
            return R.ok("查询成功", data);
        }
        AlipayTradeQueryResponse response;
        try {
            response = queryAlipayTrade(orderId);
        } catch (Exception e) {
            log.warn("查询支付宝交易状态异常 orderId={} err={}", orderId, e.getMessage());
            return R.ok("暂时无法查询支付宝支付结果", data);
        }
        if (response == null) {
            return R.ok("查询成功", data);
        }
        String tradeStatus = response.getTradeStatus();
        if (tradeStatus != null) {
            data.put("alipay_trade_status", tradeStatus);
        }
        if (!response.isSuccess()) {
            // 常见于用户尚未打开收银台/未扫码（ACQ.TRADE_NOT_EXIST），保持待支付即可
            log.info("支付宝交易查询未成功 orderId={} code={} subCode={} subMsg={}",
                    orderId, response.getCode(), response.getSubCode(), response.getSubMsg());
            return R.ok("查询成功", data);
        }
        if ("TRADE_SUCCESS".equals(tradeStatus) || "TRADE_FINISHED".equals(tradeStatus)) {
            BigDecimal paidAmount = null;
            try {
                if (response.getTotalAmount() != null) {
                    paidAmount = new BigDecimal(response.getTotalAmount());
                }
            } catch (NumberFormatException ignore) {
                // 金额解析失败按不一致处理
            }
            if (paidAmount == null || payment.getTotalAmount() == null
                    || paidAmount.compareTo(payment.getTotalAmount()) != 0) {
                log.error("支付宝交易金额与订单金额不一致 orderId={} alipayAmount={} orderAmount={}",
                        orderId, response.getTotalAmount(), payment.getTotalAmount());
                return R.fail("支付宝支付金额与订单金额不一致，请联系客服核对");
            }
            UpdateWrapper<OrderPayment> wrapper = new UpdateWrapper<>();
            wrapper.eq("order_id", orderId)
                    .eq("status", OrderPayment.STATUS_PENDING)
                    .set("status", OrderPayment.STATUS_PAID)
                    .set("alipay_trade_no", response.getTradeNo())
                    .set("paid_at", new Date());
            int updated = orderPaymentMapper.update(null, wrapper);
            if (updated > 0) {
                log.info("主动查单确认支付成功 orderId={} tradeNo={} tradeStatus={}", orderId, response.getTradeNo(), tradeStatus);
                data.put("synced", true);
                data.put("pay_status", OrderPayment.STATUS_PAID);
                return R.ok("支付成功，订单状态已更新", data);
            }
            // 并发：异步回调或超时关单已先行改状态，重新查询后返回真实状态
            OrderPayment latest = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>().eq("order_id", orderId));
            if (latest != null) {
                data.put("pay_status", latest.getStatus());
            }
            return R.ok("查询成功", data);
        }
        return R.ok("查询成功", data);
    }

    /**
     * 调用支付宝交易查询接口（alipay.trade.query），抽出为 protected 便于单测覆写。
     */
    protected AlipayTradeQueryResponse queryAlipayTrade(long orderId) throws Exception {
        AlipayTradeQueryModel model = new AlipayTradeQueryModel();
        model.setOutTradeNo(String.valueOf(orderId));
        AlipayTradeQueryRequest request = new AlipayTradeQueryRequest();
        request.setBizModel(model);
        return alipayClient.execute(request);
    }

    /**
     * 处理支付宝异步通知：验签 → 核对 app_id/seller_id/订单金额 → 幂等状态迁移 PENDING -> PAID
     */
    @Override
    public String handleAlipayNotify(Map<String, String> params) {
        try {
            if (params == null || params.isEmpty()) {
                return "failure";
            }
            String appId = config.getProperty("alipay.app-id");
            String publicKey = config.getProperty("alipay.alipay-public-key");
            if (isBlank(appId) || isBlank(publicKey)) {
                log.error("支付宝回调处理失败：ALIPAY_APP_ID 或 ALIPAY_ALIPAY_PUBLIC_KEY 未配置");
                return "failure";
            }
            String signType = params.get("sign_type");
            if (isBlank(signType)) {
                signType = "RSA2";
            }
            if (!AlipaySignature.rsaCheckV1(params, publicKey, "UTF-8", signType)) {
                log.warn("支付宝回调验签失败 out_trade_no={}", params.get("out_trade_no"));
                return "failure";
            }
            if (!appId.equals(params.get("app_id"))) {
                log.warn("支付宝回调 app_id 不匹配");
                return "failure";
            }
            String sellerId = config.getProperty("alipay.seller-id");
            if (!isBlank(sellerId) && !isBlank(params.get("seller_id")) && !sellerId.equals(params.get("seller_id"))) {
                log.warn("支付宝回调 seller_id 不匹配");
                return "failure";
            }
            String tradeStatus = params.get("trade_status");
            if (!"TRADE_SUCCESS".equals(tradeStatus) && !"TRADE_FINISHED".equals(tradeStatus)) {
                // 非成功状态无需处理，返回 success 让支付宝停止重试
                return "success";
            }
            String outTradeNo = params.get("out_trade_no");
            String amountText = params.get("total_amount");
            if (isBlank(outTradeNo) || isBlank(amountText)) {
                return "failure";
            }
            long orderId;
            BigDecimal notifiedAmount;
            try {
                orderId = Long.parseLong(outTradeNo);
                notifiedAmount = new BigDecimal(amountText);
            } catch (NumberFormatException e) {
                return "failure";
            }
            OrderPayment payment = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>().eq("order_id", orderId));
            if (payment == null) {
                log.warn("支付宝回调对应订单不存在 out_trade_no={}", outTradeNo);
                return "failure";
            }
            if (payment.getTotalAmount() == null || payment.getTotalAmount().compareTo(notifiedAmount) != 0) {
                log.warn("支付宝回调金额不一致 orderId={} expected={} notified={}",
                        orderId, payment.getTotalAmount(), notifiedAmount);
                return "failure";
            }
            String tradeNo = params.get("trade_no");
            UpdateWrapper<OrderPayment> wrapper = new UpdateWrapper<>();
            wrapper.eq("order_id", orderId)
                    .eq("status", OrderPayment.STATUS_PENDING)
                    .set("status", OrderPayment.STATUS_PAID)
                    .set("alipay_trade_no", tradeNo)
                    .set("paid_at", new Date());
            int updated = orderPaymentMapper.update(null, wrapper);
            if (updated > 0) {
                log.info("订单支付成功 orderId={} tradeNo={}", orderId, tradeNo);
                return "success";
            }
            OrderPayment latest = orderPaymentMapper.selectOne(new QueryWrapper<OrderPayment>().eq("order_id", orderId));
            if (latest != null && OrderPayment.STATUS_PAID.equals(latest.getStatus())) {
                // 重复通知：幂等返回成功
                return "success";
            }
            log.error("订单状态异常，收到支付成功通知但无法标记已支付 orderId={} status={}（如订单已取消需人工退款）",
                    orderId, latest == null ? null : latest.getStatus());
            return "failure";
        } catch (Exception e) {
            log.error("处理支付宝异步通知异常", e);
            return "failure";
        }
    }

    /**
     * 每分钟扫描：关闭超时未支付订单并释放库存；对已取消但库存未释放成功的订单做补偿重试。
     */
    @Scheduled(fixedDelayString = "${order.timeout-scan-ms:60000}",
            initialDelayString = "${order.timeout-scan-ms:60000}")
    @Override
    public void cancelExpiredOrders() {
        int minutes = timeoutMinutes > 0 ? timeoutMinutes : 15;
        Date deadline = new Date(System.currentTimeMillis() - minutes * 60_000L);
        try {
            List<OrderPayment> pending = orderPaymentMapper.selectList(new QueryWrapper<OrderPayment>()
                    .eq("status", OrderPayment.STATUS_PENDING)
                    .lt("created_at", deadline)
                    .orderByAsc("created_at")
                    .last("LIMIT 200"));
            for (OrderPayment payment : pending) {
                try {
                    if (cancelPending(payment.getOrderId()) > 0) {
                        payment.setStatus(OrderPayment.STATUS_CANCELLED);
                        releaseStockForCancelled(payment);
                    }
                } catch (Exception e) {
                    log.error("关闭超时订单失败 orderId={}", payment.getOrderId(), e);
                }
            }
            // 处理异常中断遗留的“回补中”占位：超过 10 分钟仍为 2 的，恢复为 0 以便重试
            UpdateWrapper<OrderPayment> staleClaimWrapper = new UpdateWrapper<>();
            staleClaimWrapper.eq("status", OrderPayment.STATUS_CANCELLED)
                    .eq("stock_released", 2)
                    .lt("closed_at", new Date(System.currentTimeMillis() - 10 * 60_000L))
                    .set("stock_released", 0);
            orderPaymentMapper.update(null, staleClaimWrapper);
            List<OrderPayment> cancelledWithoutRelease = orderPaymentMapper.selectList(new QueryWrapper<OrderPayment>()
                    .eq("status", OrderPayment.STATUS_CANCELLED)
                    .eq("stock_released", 0)
                    .orderByAsc("created_at")
                    .last("LIMIT 200"));
            for (OrderPayment payment : cancelledWithoutRelease) {
                try {
                    releaseStockForCancelled(payment);
                } catch (Exception e) {
                    log.error("重试回补库存失败 orderId={}", payment.getOrderId(), e);
                }
            }
        } catch (Exception e) {
            log.error("扫描超时订单任务异常", e);
        }
    }

    /**
     * 订单列表：按订单号分组返回，补充支付状态与订单总金额
     */
    @Override
    public Object list(OrderParam orderParam) {
        Integer userId = orderParam == null ? null : orderParam.getUserId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        QueryWrapper<Order> orderQueryWrapper = new QueryWrapper<>();
        orderQueryWrapper.eq("user_id", userId);
        orderQueryWrapper.orderByAsc("order_time");
        List<Order> orderList = this.list(orderQueryWrapper);
        if (orderList.isEmpty()) {
            return R.ok(new ArrayList<>());
        }
        Set<Integer> productIds = new LinkedHashSet<>();
        Set<Long> orderIds = new LinkedHashSet<>();
        for (Order order : orderList) {
            productIds.add(order.getProductId());
            orderIds.add(order.getOrderId());
        }
        Map<Long, OrderPayment> paymentMap = new HashMap<>();
        List<OrderPayment> payments = orderPaymentMapper.selectList(new QueryWrapper<OrderPayment>()
                .eq("user_id", userId).in("order_id", orderIds));
        for (OrderPayment payment : payments) {
            paymentMap.put(payment.getOrderId(), payment);
        }
        ProductIdsParam productIdsParam = new ProductIdsParam();
        productIdsParam.setProductIds(new ArrayList<>(productIds));
        List<Product> productList = productClient.ids(productIdsParam);
        Map<Integer, Product> productMap = new HashMap<>();
        if (productList != null) {
            for (Product product : productList) {
                productMap.put(product.getProductId(), product);
            }
        }
        Map<Long, List<Order>> listMap = orderList.stream()
                .collect(Collectors.groupingBy(Order::getOrderId, LinkedHashMap::new, Collectors.toList()));
        List<List<OrderVo>> result = new ArrayList<>();
        for (Map.Entry<Long, List<Order>> entry : listMap.entrySet()) {
            List<OrderVo> orderVos = new ArrayList<>();
            OrderPayment payment = paymentMap.get(entry.getKey());
            for (Order order : entry.getValue()) {
                OrderVo orderVo = new OrderVo();
                Product product = productMap.get(order.getProductId());
                orderVo.setProductName(product == null ? "商品已下架" : product.getProductName());
                orderVo.setProductPicture(product == null ? null : product.getProductPicture());
                orderVo.setId(order.getId());
                orderVo.setOrderId(order.getOrderId());
                orderVo.setOrderTime(order.getOrderTime());
                orderVo.setProductNum(order.getProductNum());
                orderVo.setProductId(order.getProductId());
                orderVo.setProductPrice(order.getProductPrice());
                orderVo.setUserId(order.getUserId());
                if (payment != null) {
                    orderVo.setPayStatus(payment.getStatus());
                    orderVo.setTotalAmount(payment.getTotalAmount());
                }
                orderVos.add(orderVo);
            }
            result.add(orderVos);
        }
        R ok = R.ok(result);
        log.info("订单列表查询完成 userId={} orderCount={}", userId, listMap.size());
        return ok;
    }

    /**
     * 检查订单中是否包含要删除的商品（管理端商品删除前调用）
     */
    @Override
    public Object check(Integer productId) {
        if (productId == null) {
            return R.fail("商品ID不能为空");
        }
        QueryWrapper<Order> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("product_id", productId);
        Long total = baseMapper.selectCount(queryWrapper);
        if (total == 0) {
            return R.ok("订单中不存在要删除的商品!");
        }
        return R.fail("订单中存在要删除的商品,删除失败!");
    }

    /**
     * 后台订单分页
     */
    @Override
    public Object adminList(PageParam pageParam) {
        int currentPage = Math.max(pageParam.getCurrentPage(), 1);
        int pageSize = Math.min(Math.max(pageParam.getPageSize(), 1), 100);
        int offset = (currentPage - 1) * pageSize;
        List<AdminOrderVo> adminOrderVoList = orderMapper.selectAdminOrders(offset, pageSize);
        Long total = Long.valueOf(orderMapper.selectAdminOrders(0, 100000).size());
        return R.ok("查询成功", adminOrderVoList, total);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
