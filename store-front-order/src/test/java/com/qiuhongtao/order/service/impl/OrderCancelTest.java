package com.qiuhongtao.order.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.qiuhongtao.order.mapper.OrderPaymentMapper;
import com.qiuhongtao.order.pojo.OrderPayment;
import com.qiuhongtao.utils.R;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用户主动取消订单的核心逻辑单测（不启动 Spring、不连库）：
 * 未找到 / 已取消幂等 / 已支付拒绝 / 待支付取消并回补库存 / 并发状态变化 5 条路径。
 */
class OrderCancelTest {

    static class TestCancelService extends OrderServiceImpl {
        int cancelPendingResult = 1;
        int cancelPendingCalls = 0;
        boolean releaseCalled = false;
        OrderPayment releasedPayment;

        @Override
        protected int cancelPending(long orderId) {
            cancelPendingCalls++;
            return cancelPendingResult;
        }

        @Override
        protected void releaseStockForCancelled(OrderPayment payment) {
            releaseCalled = true;
            releasedPayment = payment;
        }
    }

    private static OrderPayment payment(String status) {
        OrderPayment p = new OrderPayment();
        p.setOrderId(20270101000009L);
        p.setUserId(1);
        p.setTotalAmount(new BigDecimal("29.00"));
        p.setStatus(status);
        p.setCreatedAt(new Date());
        p.setStockReleased(0);
        return p;
    }

    private static TestCancelService serviceWith(Supplier<OrderPayment> supplier) throws Exception {
        OrderPaymentMapper mapper = (OrderPaymentMapper) Proxy.newProxyInstance(
                OrderPaymentMapper.class.getClassLoader(),
                new Class<?>[]{OrderPaymentMapper.class},
                (proxy, method, args) -> {
                    if ("selectOne".equals(method.getName())) {
                        return supplier.get();
                    }
                    throw new UnsupportedOperationException("未预期调用的 Mapper 方法: " + method.getName());
                });
        TestCancelService svc = new TestCancelService();
        Field mapperField = OrderServiceImpl.class.getDeclaredField("orderPaymentMapper");
        mapperField.setAccessible(true);
        mapperField.set(svc, mapper);
        return svc;
    }

    @Test
    void cancelNotFoundReturnsFail() throws Exception {
        TestCancelService svc = serviceWith(() -> null);
        R r = svc.cancel(20270101000009L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("订单不存在", r.getMsg());
        assertFalse(svc.releaseCalled);
        assertEquals(0, svc.cancelPendingCalls);
    }

    @Test
    void cancelAlreadyCancelledIsIdempotent() throws Exception {
        TestCancelService svc = serviceWith(() -> payment(OrderPayment.STATUS_CANCELLED));
        R r = svc.cancel(20270101000009L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertEquals("订单已取消", r.getMsg());
        assertFalse(svc.releaseCalled);
        assertEquals(0, svc.cancelPendingCalls);
    }

    @Test
    void cancelPaidOrderIsRejected() throws Exception {
        TestCancelService svc = serviceWith(() -> payment(OrderPayment.STATUS_PAID));
        R r = svc.cancel(20270101000009L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("订单已支付，暂不支持自助取消，请联系客服处理", r.getMsg());
        assertFalse(svc.releaseCalled);
        assertEquals(0, svc.cancelPendingCalls);
    }

    @Test
    void cancelPendingSucceedsAndReleasesStock() throws Exception {
        OrderPayment pending = payment(OrderPayment.STATUS_PENDING);
        TestCancelService svc = serviceWith(() -> pending);
        R r = svc.cancel(20270101000009L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertEquals("订单已取消", r.getMsg());
        assertEquals(1, svc.cancelPendingCalls);
        assertTrue(svc.releaseCalled);
        assertEquals(OrderPayment.STATUS_CANCELLED, svc.releasedPayment.getStatus());
    }

    @Test
    void cancelLosesRaceToPaymentCallback() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        OrderPayment pending = payment(OrderPayment.STATUS_PENDING);
        OrderPayment paid = payment(OrderPayment.STATUS_PAID);
        TestCancelService svc = serviceWith(() -> calls.getAndIncrement() == 0 ? pending : paid);
        svc.cancelPendingResult = 0; // 条件更新未命中：已被支付回调改成 PAID
        R r = svc.cancel(20270101000009L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("订单已支付，暂不支持自助取消，请联系客服处理", r.getMsg());
        assertFalse(svc.releaseCalled);
    }
}
