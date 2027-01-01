package com.qiuhongtao.service;

import com.qiuhongtao.param.PageParam;


public interface OrderService {

    /**
     * 分页查询订单数据
     * @param pageParam
     * @return
     */
    Object list(PageParam pageParam);

    /**
     * 售后/退款申请分页
     */
    Object refundList(PageParam pageParam);

    /**
     * 审核售后/退款申请（approve=true 通过，false 拒绝）
     */
    Object auditRefund(Long refundId, Boolean approve, String remark);
}
