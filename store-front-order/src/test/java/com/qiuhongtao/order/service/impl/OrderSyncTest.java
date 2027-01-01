package com.qiuhongtao.order.service.impl;

import com.alipay.api.response.AlipayTradeQueryResponse;
import com.qiuhongtao.order.mapper.OrderPaymentMapper;
import com.qiuhongtao.order.pojo.OrderPayment;
import com.qiuhongtao.utils.R;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 主动查单兜底（POST /order/sync）单测（不启动 Spring、不连库、不真正调用支付宝）：
 * 订单不存在 / 已支付/已取消直接返回 / 未支付且支付宝未成功不修改 / 支付宝支付成功且金额一致则更新 /
 * 金额不一致拒绝 / 查询异常不影响 / 并发被回调抢先时返回真实状态。
 */
class OrderSyncTest {

    static class TestSyncService extends OrderServiceImpl {
        AlipayTradeQueryResponse response;
        Exception error;
        int queryCalls = 0;

        @Override
        protected AlipayTradeQueryResponse queryAlipayTrade(long orderId) throws Exception {
            queryCalls++;
            if (error != null) {
                throw error;
            }
            return response;
        }
    }

    private static OrderPayment payment(String status) {
        OrderPayment p = new OrderPayment();
        p.setOrderId(20270101000011L);
        p.setUserId(1);
        p.setTotalAmount(new BigDecimal("29.00"));
        p.setStatus(status);
        p.setCreatedAt(new Date());
        p.setStockReleased(0);
        return p;
    }

    private static AlipayTradeQueryResponse tradeResponse(String code, String tradeStatus, String totalAmount) {
        AlipayTradeQueryResponse r = new AlipayTradeQueryResponse();
        r.setCode(code);
        r.setMsg("Success");
        r.setTradeStatus(tradeStatus);
        r.setTotalAmount(totalAmount);
        r.setTradeNo("2027010122001406830510437160");
        return r;
    }

    private static TestSyncService service(Supplier<OrderPayment> selectOne, int updateResult) throws Exception {
        OrderPaymentMapper mapper = (OrderPaymentMapper) Proxy.newProxyInstance(
                OrderPaymentMapper.class.getClassLoader(),
                new Class<?>[]{OrderPaymentMapper.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "selectOne":
                            return selectOne.get();
                        case "update":
                            return updateResult;
                        default:
                            throw new UnsupportedOperationException("未预期的 Mapper 方法: " + method.getName());
                    }
                });
        TestSyncService svc = new TestSyncService();
        Field f = OrderServiceImpl.class.getDeclaredField("orderPaymentMapper");
        f.setAccessible(true);
        f.set(svc, mapper);
        return svc;
    }

    @Test
    void syncOrderNotFoundReturnsFail() throws Exception {
        TestSyncService svc = service(() -> null, 0);
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertEquals("订单不存在", r.getMsg());
        assertEquals(0, svc.queryCalls);
    }

    @Test
    void syncAlreadyPaidDoesNotQueryAlipay() throws Exception {
        TestSyncService svc = service(() -> payment(OrderPayment.STATUS_PAID), 0);
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertEquals(0, svc.queryCalls);
        Map<?, ?> data = (Map<?, ?>) r.getData();
        assertEquals("PAID", data.get("pay_status"));
        assertEquals(false, data.get("synced"));
    }

    @Test
    void syncCancelledOrderDoesNotQueryAlipay() throws Exception {
        TestSyncService svc = service(() -> payment(OrderPayment.STATUS_CANCELLED), 0);
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        assertEquals(0, svc.queryCalls);
        assertEquals("CANCELLED", ((Map<?, ?>) r.getData()).get("pay_status"));
    }

    @Test
    void syncPendingAndAlipayTradeNotExistKeepsPending() throws Exception {
        TestSyncService svc = service(() -> payment(OrderPayment.STATUS_PENDING), 0);
        AlipayTradeQueryResponse resp = new AlipayTradeQueryResponse();
        resp.setCode("40004");
        resp.setMsg("Business Failed");
        resp.setSubCode("ACQ.TRADE_NOT_EXIST");
        resp.setSubMsg("交易不存在");
        svc.response = resp;
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        Map<?, ?> data = (Map<?, ?>) r.getData();
        assertEquals("PENDING", data.get("pay_status"));
        assertEquals(false, data.get("synced"));
        assertEquals(1, svc.queryCalls);
    }

    @Test
    void syncPendingAndWaitBuyerPayKeepsPending() throws Exception {
        TestSyncService svc = service(() -> payment(OrderPayment.STATUS_PENDING), 0);
        svc.response = tradeResponse("10000", "WAIT_BUYER_PAY", "29.00");
        R r = svc.syncPayStatus(20270101000011L, 1);
        Map<?, ?> data = (Map<?, ?>) r.getData();
        assertEquals("PENDING", data.get("pay_status"));
        assertEquals("WAIT_BUYER_PAY", data.get("alipay_trade_status"));
        assertEquals(false, data.get("synced"));
    }

    @Test
    void syncPendingTradeSuccessWithSameAmountMarksPaid() throws Exception {
        TestSyncService svc = service(() -> payment(OrderPayment.STATUS_PENDING), 1);
        svc.response = tradeResponse("10000", "TRADE_SUCCESS", "29.00");
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        Map<?, ?> data = (Map<?, ?>) r.getData();
        assertEquals("PAID", data.get("pay_status"));
        assertEquals(true, data.get("synced"));
        assertTrue(r.getMsg().contains("支付成功"));
    }

    @Test
    void syncAmountMismatchIsRejected() throws Exception {
        TestSyncService svc = service(() -> payment(OrderPayment.STATUS_PENDING), 1);
        svc.response = tradeResponse("10000", "TRADE_SUCCESS", "0.01");
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.FAIL_CODE, r.getCode());
        assertTrue(r.getMsg().contains("金额"));
    }

    @Test
    void syncQueryExceptionIsSwallowedAsPending() throws Exception {
        TestSyncService svc = service(() -> payment(OrderPayment.STATUS_PENDING), 0);
        svc.error = new RuntimeException("connect timeout");
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        Map<?, ?> data = (Map<?, ?>) r.getData();
        assertEquals("PENDING", data.get("pay_status"));
        assertFalse((Boolean) data.get("synced"));
    }

    @Test
    void syncLosesRaceToCallbackReturnsLatestStatus() throws Exception {
        AtomicInteger selects = new AtomicInteger(0);
        OrderPayment pending = payment(OrderPayment.STATUS_PENDING);
        OrderPayment paid = payment(OrderPayment.STATUS_PAID);
        TestSyncService svc = service(() -> selects.getAndIncrement() == 0 ? pending : paid, 0);
        svc.response = tradeResponse("10000", "TRADE_SUCCESS", "29.00");
        R r = svc.syncPayStatus(20270101000011L, 1);
        assertEquals(R.SUCCESS_CODE, r.getCode());
        Map<?, ?> data = (Map<?, ?>) r.getData();
        assertEquals("PAID", data.get("pay_status"));
        assertEquals(false, data.get("synced"));
    }
}
