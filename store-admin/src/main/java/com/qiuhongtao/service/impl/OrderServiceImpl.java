package com.qiuhongtao.service.impl;

import com.qiuhongtao.clients.OrderClient;
import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.service.OrderService;
import com.qiuhongtao.utils.R;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;


@Service
@Slf4j
public class OrderServiceImpl implements OrderService {

    @Autowired
    private OrderClient orderClient;

    /**
     * 分页查询订单数据
     *
     * @param pageParam
     * @return
     */
    @Override
    public Object list(PageParam pageParam) {

        R r = orderClient.adminList(pageParam);

        log.info("OrderServiceImpl.list业务结束，结果:{}",r);

        return r;
    }

    @Override
    public Object refundList(PageParam pageParam) {
        R r = orderClient.refundList(pageParam);
        log.info("OrderServiceImpl.refundList业务结束，code:{}", r == null ? null : r.getCode());
        return r;
    }

    @Override
    public Object auditRefund(Long refundId, Boolean approve, String remark) {
        java.util.Map<String, Object> body = new java.util.HashMap<>();
        body.put("refund_id", refundId);
        body.put("approve", approve == null ? Boolean.FALSE : approve);
        body.put("remark", remark);
        R r = orderClient.refundAudit(body);
        log.info("OrderServiceImpl.auditRefund refundId={} approve={} code={}", refundId, approve, r == null ? null : r.getCode());
        return r;
    }
}
