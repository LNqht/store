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
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 订单“继续支付”核心逻辑单测（不启动 Spring、不连数据库/支付宝）：
 * 覆盖未找到、已支付、已取消、超时、可重新生成支付表单 5 条路径。
 */
class OrderRepayTest {

    /** 覆写支付宝表单生成，避免单测依赖支付宝 SDK/密钥 */
    static class TestOrderService extends OrderServiceImpl {
        String form = "<form id=\"punchout_form\"></form>";

        @Override
        protected String createAlipayPagePayForm(long orderId, BigDecimal totalAmount) {
            return form;
        }
    }

    private static OrderPayment payment(String status, long createdAtMillis) {
        OrderPayment p = new OrderPayment();
        p.setOrderId(20270101000001L);
        p.setUserId(1);
        p.setTotalAmount(new BigDecimal("29.00"));
        p.setStatus(status);
        p.setCreatedAt(new Date(createdAtMillis));
        return p;
    }

    @SuppressWarnings("unchecked")
    private static TestOrderService serviceReturning(final OrderPayment payment) throws Exception {
        final AtomicReference<OrderPayment> holder = new AtomicReference<>(payment);
        final AtomicReference<Wrapper> lastWrapper = new AtomicReference<>();
        OrderPaymentMapper mapper = (OrderPaymentMapper) Proxy.newProxyInstance(
                OrderPaymentMapper.class.getClassLoader(),
                new Class<?>[]{OrderPaymentMapper.class},
                (proxy, method, args) -> {
                    if ("selectOne".equals(method.getName())) {
                        lastWrapper.set((Wrapper) args[0]);
                        return holder.get();
                    }
                    throw new UnsupportedOperationException("未预期调用的 Mapper 方法: " + method.getName());
                });
        TestOrderService svc = new TestOrderService();
        Field mapperField = OrderServiceImpl.class.getDeclaredField("orderPaymentMapper");
        mapperField.setAccessible(true);
        mapperField.set(svc, mapper);
        Field timeoutField = OrderServiceImpl.class.getDeclaredField("timeoutMinutes");
        timeoutField.setAccessible(true);
        timeoutField.setInt(svc, 15);
        return svc;
    }

    @Test
    void notFoundReturnsFail() throws Exception {
        TestOrderService svc = serviceReturning(null);
        R r = svc.repay(20270101000001L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("订单不存在", r.getMsg());
        assertNull(r.getData());
    }

    @Test
    void paidOrderIsRejected() throws Exception {
        TestOrderService svc = serviceReturning(payment(OrderPayment.STATUS_PAID, System.currentTimeMillis()));
        R r = svc.repay(20270101000001L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("该订单已支付，无需重复支付", r.getMsg());
    }

    @Test
    void cancelledOrderIsRejected() throws Exception {
        TestOrderService svc = serviceReturning(payment(OrderPayment.STATUS_CANCELLED, System.currentTimeMillis()));
        R r = svc.repay(20270101000001L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("该订单已取消，请重新下单", r.getMsg());
    }

    @Test
    void expiredPendingOrderIsRejected() throws Exception {
        long sixteenMinutesAgo = System.currentTimeMillis() - 16 * 60_000L;
        TestOrderService svc = serviceReturning(payment(OrderPayment.STATUS_PENDING, sixteenMinutesAgo));
        R r = svc.repay(20270101000001L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("订单已超过支付时限，请重新下单", r.getMsg());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pendingWithinTimeReturnsFreshPayForm() throws Exception {
        OrderPayment p = payment(OrderPayment.STATUS_PENDING, System.currentTimeMillis() - 60_000L);
        TestOrderService svc = serviceReturning(p);
        R r = svc.repay(20270101000001L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertTrue(r.getData() instanceof Map);
        Map<String, Object> data = (Map<String, Object>) r.getData();
        assertEquals(20270101000001L, data.get("order_id"));
        assertEquals(new BigDecimal("29.00"), data.get("total_amount"));
        assertEquals(OrderPayment.STATUS_PENDING, data.get("pay_status"));
        assertEquals(svc.form, data.get("pay_form"));
        assertNotEquals(null, data.get("pay_form"));
    }
}
