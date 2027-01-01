package com.qiuhongtao.order.service.impl;

import com.qiuhongtao.order.mapper.OrderPaymentMapper;
import com.qiuhongtao.order.mapper.OrderRefundMapper;
import com.qiuhongtao.order.pojo.OrderPayment;
import com.qiuhongtao.order.pojo.OrderRefund;
import com.qiuhongtao.utils.R;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 售后/退款申请核心逻辑单测（不启动 Spring、不连库、不真正调用支付宝）：
 * 未支付拒绝 / 已支付提交成功 / 处理中重复提交拒绝 / 被拒后重新提交 / 审核通过（原路退款） / 支付宝退款失败不改状态 / 重复审核拒绝。
 */
class OrderRefundTest {

    static class TestRefundService extends OrderServiceImpl {
        String fundChange = "Y";
        Exception alipayError = null;
        int alipayCalls = 0;

        @Override
        protected String refundViaAlipay(OrderRefund refund, String reason) throws Exception {
            alipayCalls++;
            if (alipayError != null) {
                throw alipayError;
            }
            return fundChange;
        }
    }

    private static OrderPayment payment(String status) {
        OrderPayment p = new OrderPayment();
        p.setOrderId(20270101000010L);
        p.setUserId(1);
        p.setTotalAmount(new BigDecimal("35.00"));
        p.setStatus(status);
        p.setCreatedAt(new Date());
        p.setStockReleased(0);
        return p;
    }

    private static OrderRefund refund(String status) {
        OrderRefund r = new OrderRefund();
        r.setRefundId(7L);
        r.setOrderId(20270101000010L);
        r.setUserId(1);
        r.setReason("商品有划痕");
        r.setAmount(new BigDecimal("35.00"));
        r.setStatus(status);
        r.setCreatedAt(new Date());
        return r;
    }

    private static TestRefundService service(OrderPayment payment,
                                              Supplier<OrderRefund> selectOneRefund,
                                              Supplier<OrderRefund> selectByIdRefund,
                                              AtomicReference<OrderRefund> inserted,
                                              AtomicInteger refundUpdates,
                                              int updateResult) throws Exception {
        OrderPaymentMapper paymentMapper = (OrderPaymentMapper) Proxy.newProxyInstance(
                OrderPaymentMapper.class.getClassLoader(),
                new Class<?>[]{OrderPaymentMapper.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "selectOne":
                            return payment;
                        case "update":
                            return 1;
                        default:
                            throw new UnsupportedOperationException("未预期的 PaymentMapper 方法: " + method.getName());
                    }
                });
        OrderRefundMapper refundMapper = (OrderRefundMapper) Proxy.newProxyInstance(
                OrderRefundMapper.class.getClassLoader(),
                new Class<?>[]{OrderRefundMapper.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "selectOne":
                            return selectOneRefund == null ? null : selectOneRefund.get();
                        case "selectById":
                            return selectByIdRefund == null ? null : selectByIdRefund.get();
                        case "insert":
                            if (inserted != null) {
                                OrderRefund r = (OrderRefund) args[0];
                                r.setRefundId(99L);
                                inserted.set(r);
                            }
                            return 1;
                        case "update":
                            if (refundUpdates != null) {
                                refundUpdates.incrementAndGet();
                            }
                            return updateResult;
                        default:
                            throw new UnsupportedOperationException("未预期的 RefundMapper 方法: " + method.getName());
                    }
                });
        TestRefundService svc = new TestRefundService();
        Field pf = OrderServiceImpl.class.getDeclaredField("orderPaymentMapper");
        pf.setAccessible(true);
        pf.set(svc, paymentMapper);
        Field rf = OrderServiceImpl.class.getDeclaredField("orderRefundMapper");
        rf.setAccessible(true);
        rf.set(svc, refundMapper);
        return svc;
    }

    @Test
    void refundPendingOrderRejected() throws Exception {
        TestRefundService svc = service(payment(OrderPayment.STATUS_PENDING), null, null, null, null, 0);
        R r = svc.applyRefund(20270101000010L, "不想要了", 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertTrue(r.getMsg().contains("尚未支付"));
    }

    @Test
    void refundWithTooShortReasonRejected() throws Exception {
        TestRefundService svc = service(payment(OrderPayment.STATUS_PAID), null, null, null, null, 0);
        R r = svc.applyRefund(20270101000010L, "a", 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertTrue(r.getMsg().contains("售后原因"));
    }

    @Test
    void refundPaidOrderInsertsAppliedRecord() throws Exception {
        AtomicReference<OrderRefund> inserted = new AtomicReference<>();
        TestRefundService svc = service(payment(OrderPayment.STATUS_PAID), null, null, inserted, null, 0);
        R r = svc.applyRefund(20270101000010L, "商品有划痕，申请退款", 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        OrderRefund saved = inserted.get();
        assertNotNull(saved);
        assertEquals(OrderRefund.STATUS_APPLIED, saved.getStatus());
        assertEquals(1, saved.getUserId());
        assertEquals(0, new BigDecimal("35.00").compareTo(saved.getAmount()));
        assertEquals("商品有划痕，申请退款", saved.getReason());
    }

    @Test
    void refundDuplicateAppliedRejected() throws Exception {
        TestRefundService svc = service(payment(OrderPayment.STATUS_PAID),
                () -> refund(OrderRefund.STATUS_APPLIED), null, null, null, 0);
        R r = svc.applyRefund(20270101000010L, "还是想退款", 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertTrue(r.getMsg().contains("正在处理中"));
    }

    @Test
    void refundRejectedCanBeResubmitted() throws Exception {
        TestRefundService svc = service(payment(OrderPayment.STATUS_PAID),
                () -> refund(OrderRefund.STATUS_REJECTED), null, null, null, 1);
        R r = svc.applyRefund(20270101000010L, "补充说明：屏幕有坏点", 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertTrue(r.getMsg().contains("重新提交"));
    }

    @Test
    void auditAppliedRefundCallsAlipayAndApproves() throws Exception {
        AtomicInteger updates = new AtomicInteger(0);
        TestRefundService svc = service(payment(OrderPayment.STATUS_PAID), null,
                () -> refund(OrderRefund.STATUS_APPLIED), null, updates, 1);
        R r = svc.auditRefund(7L, true, "同意退款");
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertTrue(r.getMsg().contains("原路退款"));
        assertEquals(1, svc.alipayCalls);
        assertEquals(1, updates.get());
    }

    @Test
    void auditAlipayFailureKeepsApplicationUntouched() throws Exception {
        AtomicInteger updates = new AtomicInteger(0);
        TestRefundService svc = service(payment(OrderPayment.STATUS_PAID), null,
                () -> refund(OrderRefund.STATUS_APPLIED), null, updates, 1);
        svc.alipayError = new IllegalStateException("支付宝退款失败：交易不存在");
        R r = svc.auditRefund(7L, true, "同意退款");
        assertEquals(R.FAIL_CODE, r.getCode());
        assertTrue(r.getMsg().contains("支付宝退款失败"));
        assertEquals(1, svc.alipayCalls);
        // 支付宝退款失败时不修改售后单状态，管理员可重试
        assertEquals(0, updates.get());
    }

    @Test
    void auditRejectOnlyMarksRejectedWithoutAlipayCall() throws Exception {
        AtomicInteger updates = new AtomicInteger(0);
        TestRefundService svc = service(null, null,
                () -> refund(OrderRefund.STATUS_APPLIED), null, updates, 1);
        R r = svc.auditRefund(7L, false, "不符合退款条件");
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertTrue(r.getMsg().contains("已拒绝"));
        assertEquals(0, svc.alipayCalls);
        assertEquals(1, updates.get());
    }

    @Test
    void auditAlreadyHandledRefundRejected() throws Exception {
        TestRefundService svc = service(null, null, () -> refund(OrderRefund.STATUS_APPROVED), null, null, 0);
        R r = svc.auditRefund(7L, false, "");
        assertEquals(R.FAIL_CODE, r.getCode());
        assertTrue(r.getMsg().contains("已处理"));
    }
}
