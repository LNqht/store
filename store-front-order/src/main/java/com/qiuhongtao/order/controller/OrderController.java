package com.qiuhongtao.order.controller;

import com.qiuhongtao.order.service.OrderService;
import com.qiuhongtao.param.OrderParam;
import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.utils.R;
import com.store.security.AuthContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/order")
public class OrderController {

    @Autowired
    private OrderService orderService;

    /**
     * 提交订单。userId 从 JWT 取，前端传入的 user_id/价格/总价全部忽略。
     * 前端需额外提交 request_id（UUID）用于防重复下单。
     */
    @PostMapping("save")
    public Object save(@RequestBody OrderParam orderParam) {
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        return orderService.save(orderParam, userId);
    }

    /**
     * 我的订单列表（仅返回当前登录用户的订单）
     */
    @PostMapping("/list")
    public Object list(@RequestBody(required = false) OrderParam orderParam) {
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        if (orderParam == null) {
            orderParam = new OrderParam();
        }
        orderParam.setUserId(userId);
        return orderService.list(orderParam);
    }

    /**
     * 待支付订单继续支付：重新生成支付宝支付表单（仅本人、仅 PENDING 且未超时）
     */
    @PostMapping("/pay")
    public Object pay(@RequestBody Map<String, Object> body) {
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        Object raw = body == null ? null : body.get("order_id");
        if (raw == null || String.valueOf(raw).trim().isEmpty()) {
            return R.fail("订单号不能为空");
        }
        long orderId;
        try {
            orderId = Long.parseLong(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return R.fail("订单号格式不正确");
        }
        return orderService.repay(orderId, userId);
    }

    /**
     * 用户取消待支付订单（仅本人、仅 PENDING；释放预扣库存）
     */
    @PostMapping("/cancel")
    public Object cancel(@RequestBody Map<String, Object> body) {
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        Object raw = body == null ? null : body.get("order_id");
        if (raw == null || String.valueOf(raw).trim().isEmpty()) {
            return R.fail("订单号不能为空");
        }
        long orderId;
        try {
            orderId = Long.parseLong(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return R.fail("订单号格式不正确");
        }
        return orderService.cancel(orderId, userId);
    }

    /**
     * 管理端：检查订单是否包含某商品（ADMIN）
     */
    @PostMapping("/check")
    public Object check(@RequestBody Integer productId) {
        return orderService.check(productId);
    }

    /**
     * 管理端订单分页（ADMIN）
     */
    @PostMapping("/admin/list")
    public Object adminList(@RequestBody PageParam pageParam) {
        return orderService.adminList(pageParam);
    }

    /**
     * 支付宝异步通知入口（公开访问，但必须验签；返回纯文本 success/failure）
     */
    @PostMapping(value = "alipay/notify", produces = "text/plain;charset=UTF-8")
    public String alipayNotify(@RequestParam Map<String, String> params) {
        return orderService.handleAlipayNotify(params);
    }
}
