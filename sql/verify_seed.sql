-- 导入 init_full.sql 后运行本文件，核对各库表数量（期望值见注释）。
SELECT 'store_user.user'            AS item, COUNT(*) AS cnt FROM `store_user`.`user`            -- 期望 2
UNION ALL SELECT 'store_user.address',           COUNT(*) FROM `store_user`.`address`          -- 期望 2
UNION ALL SELECT 'store_product.product',        COUNT(*) FROM `store_product`.`product`       -- 期望 15
UNION ALL SELECT 'store_product.product_picture',COUNT(*) FROM `store_product`.`product_picture` -- 期望 12
UNION ALL SELECT 'store_order.orders',           COUNT(*) FROM `store_order`.`orders`          -- 期望 1
UNION ALL SELECT 'store_order.order_payment',    COUNT(*) FROM `store_order`.`order_payment`   -- 期望 1
UNION ALL SELECT 'store_cart.cart',              COUNT(*) FROM `store_cart`.`cart`             -- 期望 1
UNION ALL SELECT 'store_collect.collect',        COUNT(*) FROM `store_collect`.`collect`       -- 期望 1
UNION ALL SELECT 'store_category.category',      COUNT(*) FROM `store_category`.`category`     -- 期望 4
UNION ALL SELECT 'store_carousel.carousel',      COUNT(*) FROM `store_carousel`.`carousel`     -- 期望 3
UNION ALL SELECT 'store_admin.admin_user',       COUNT(*) FROM `store_admin`.`admin_user`      -- 期望 1
;

-- 业务查询抽样：热门手机（期望返回 7 行）、已支付订单（期望返回 1 行）
SELECT '--- 热门手机（按销量） ---' AS section;
SELECT product_id, product_name, product_selling_price, product_num, product_sales
FROM `store_product`.`product` WHERE category_id = '1' ORDER BY product_sales DESC LIMIT 7;

SELECT '--- 订单与支付状态 ---' AS section;
SELECT o.order_id, o.user_id, o.product_id, o.product_num, o.product_price, p.status, p.total_amount
FROM `store_order`.`orders` o JOIN `store_order`.`order_payment` p ON o.order_id = p.order_id;
