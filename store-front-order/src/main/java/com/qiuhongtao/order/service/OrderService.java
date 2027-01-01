package com.qiuhongtao.order.service;

import com.qiuhongtao.param.OrderParam;
import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.pojo.Order;
import com.baomidou.mybatisplus.extension.service.IService;
import com.qiuhongtao.utils.R;

import java.util.Map;

public interface OrderService extends IService<Order> {

    /**
     * 订单保存业务
     * @param orderParam 前端参数（仅 productID/num/request_id 被信任）
     * @param userId 从 JWT 解析出的当前消费者用户 id
     * @return
     */
    R save(OrderParam orderParam, Integer userId);

    /**
     * 订单数据查询业务
     * @param orderParam
     * @return
     */
    Object list(OrderParam orderParam);

    /**
     * 待支付订单重新生成支付宝支付表单（供订单页“继续支付”使用）
     * 仅允许订单所属用户操作，且订单必须仍为 PENDING 且在支付时限内。
     * @param orderId 订单号
     * @param userId 当前登录用户 id（从 JWT 解析）
     * @return R.code=001 时 data={order_id,total_amount,pay_status,pay_form}
     */
    R repay(Long orderId, Integer userId);

    /**
     * 用户主动取消待支付订单（仅本人、仅 PENDING）：
     * 状态 PENDING -> CANCELLED（条件更新防并发），并回补预扣库存（releaseStock 失败由定时任务补偿重试）。
     * @param orderId 订单号
     * @param userId 当前登录用户 id（从 JWT 解析）
     * @return R.code=001 表示已取消（含幂等：已取消再次调用也返回成功）
     */
    R cancel(Long orderId, Integer userId);

    /**
     * 主动查询支付宝交易状态（alipay.trade.query）兜底：
     * 用于支付宝同步回跳订单页时确认支付结果，防止异步回调延迟或丢失导致订单一直“待支付”。
     * 仅本人订单；仅 PENDING 订单会查询支付宝；若支付宝返回 TRADE_SUCCESS/TRADE_FINISHED 且金额一致，
     * 条件更新 PENDING -> PAID（与异步回调幂等并存）。返回 data={order_id,pay_status,total_amount,synced,alipay_trade_status?}。
     */
    R syncPayStatus(Long orderId, Integer userId);

    /**
     * 用户提交售后/退款申请（仅本人、仅 PAID 订单；同一订单保留一条申请，被拒绝后可重新提交）
     * @param orderId 订单号
     * @param reason  申请原因（2~200 字）
     * @param userId  当前登录用户 id（从 JWT 解析）
     * @return R.code=001 表示申请已提交
     */
    R applyRefund(Long orderId, String reason, Integer userId);

    /**
     * 查询当前用户的售后/退款申请列表
     */
    R listRefunds(Integer userId);

    /**
     * 管理端：售后/退款申请分页（按提交时间倒序）
     */
    R adminRefundList(PageParam pageParam);

    /**
     * 管理端：审核售后/退款申请（仅 APPLIED 可审核；条件更新防重复审核）
     */
    R auditRefund(Long refundId, boolean approve, String remark);

    /**
     * 评价资格校验：当前用户是否存在“包含该商品且已支付”的订单
     * @return R.ok(data={eligible:boolean, order_id:Long})
     */
    R reviewEligible(Integer productId, Integer userId);

    /**
     * 检查订单是否包含要删除的商品
     * @param productId
     * @return
     */
    Object check(Integer productId);

    /**
     * 分页查询订单数据
     * @param pageParam
     * @return
     */
    Object adminList(PageParam pageParam);

    /**
     * 处理支付宝异步通知（验签、核对金额、幂等更新支付状态）
     * @return 返回给支付宝的纯文本：success 或 failure
     */
    String handleAlipayNotify(Map<String, String> params);

    /**
     * 定时任务：关闭超时未支付订单并释放预扣库存（可重试）
     */
    void cancelExpiredOrders();

}
