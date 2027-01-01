package com.qiuhongtao.clients;

import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.utils.R;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(value = "order-service")
public interface OrderClient {


    /**
     * 检查商品有没有被引用,有取消删除!
     * @param productId
     * @return
     */
    @PostMapping("/order/check")
    R checkProduct(Integer productId);


    @PostMapping("order/admin/list")
    R adminList(@RequestBody PageParam pageParam);

    /**
     * 管理端：售后/退款申请分页
     */
    @PostMapping("/order/admin/refund/list")
    R refundList(@RequestBody PageParam pageParam);

    /**
     * 管理端：审核售后/退款申请
     */
    @PostMapping("/order/admin/refund/audit")
    R refundAudit(@RequestBody java.util.Map<String, Object> body);

    /**
     * 用户端：校验当前用户是否购买并支付过某商品（商品评价资格校验，透传用户 JWT）
     */
    @PostMapping("/order/review/eligible")
    R reviewEligible(@RequestBody java.util.Map<String, Object> body);

}
