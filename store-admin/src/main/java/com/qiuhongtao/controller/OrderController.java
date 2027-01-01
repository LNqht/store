package com.qiuhongtao.controller;

import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.service.OrderService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;


@RestController
@RequestMapping("order")
public class OrderController
{
    @Autowired
    private OrderService orderService;

    @GetMapping("list")
    public Object list(PageParam pageParam){

        return orderService.list(pageParam);
    }

    /**
     * 售后/退款申请分页
     */
    @GetMapping("refund/list")
    public Object refundList(PageParam pageParam) {
        return orderService.refundList(pageParam);
    }

    /**
     * 审核售后/退款申请
     */
    @PostMapping("refund/audit")
    public Object refundAudit(@RequestParam Long refundId,
                              @RequestParam Boolean approve,
                              @RequestParam(required = false) String remark) {
        return orderService.auditRefund(refundId, approve, remark);
    }

}
