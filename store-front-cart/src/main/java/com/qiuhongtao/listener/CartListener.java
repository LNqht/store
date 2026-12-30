package com.qiuhongtao.listener;


import com.qiuhongtao.param.CartClearParam;
import com.qiuhongtao.service.CartService;
import org.springframework.amqp.rabbit.annotation.Exchange;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.QueueBinding;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class CartListener {


    @Autowired
    private CartService cartService;

    /**
     * 购物车数据清空监听（v2）：只按 userId + productIds 清空，不再信任客户端提交的购物车行 id。
     * 使用新的 routingKey/queue 名，避免旧版本遗留的 List<Integer> 消息反序列化失败。
     */
    @RabbitListener(bindings = @QueueBinding(
            value = @Queue(name = "clear.queue.v2"),
            exchange = @Exchange("topic.ex"),
            key = "clear.cart.v2"
    ))
    public void clearCart(CartClearParam cartClearParam) {
        if (cartClearParam == null) {
            return;
        }
        cartService.clearByUserAndProducts(cartClearParam.getUserId(), cartClearParam.getProductIds());
    }

}
