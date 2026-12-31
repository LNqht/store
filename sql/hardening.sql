-- ============================================================================
-- b2c-cloud-store 安全加固数据库变更（2026-12-30）
-- 执行前请先备份数据库！本文件只包含本次改造必需的/建议的增量变更。
-- ⚠️ 全新重建/空实例请直接执行 sql/init_full.sql（已包含全部表结构与演示数据，
--    且已包含本文件内容），不要再单独执行本文件。本文件仅供“已有数据库、需要保留
--    原数据”的实例做增量升级使用。
-- ============================================================================

-- ============================================================================
-- 1. store_order 库：新增支付主表（必须执行）
--    订单行仍在 orders 表中（一个商品一行，同订单共享 order_id）；
--    order_payment 保存每个订单号唯一的金额、支付状态、幂等键与库存回补标记。
-- ============================================================================
-- USE store_order;
CREATE TABLE IF NOT EXISTS `order_payment` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `order_id` BIGINT NOT NULL COMMENT '业务订单号（orders.order_id）',
  `user_id` INT NOT NULL COMMENT '下单用户ID',
  `total_amount` DECIMAL(12,2) NOT NULL COMMENT '订单总金额（服务端计算）',
  `status` VARCHAR(20) NOT NULL COMMENT 'PENDING-待支付 / PAID-已支付 / CANCELLED-已取消',
  `idempotency_key` VARCHAR(64) NOT NULL COMMENT '前端 request_id，用于下单幂等',
  `alipay_trade_no` VARCHAR(64) DEFAULT NULL COMMENT '支付宝交易号',
  `stock_released` TINYINT NOT NULL DEFAULT 0 COMMENT '取消订单后库存回补状态：0未回补 2回补中 1已回补',
  `created_at` DATETIME NOT NULL COMMENT '创建时间',
  `paid_at` DATETIME DEFAULT NULL COMMENT '支付时间',
  `closed_at` DATETIME DEFAULT NULL COMMENT '关闭时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_payment_order_id` (`order_id`),
  UNIQUE KEY `uk_order_payment_user_request` (`user_id`, `idempotency_key`),
  KEY `idx_order_payment_status_created` (`status`, `created_at`),
  KEY `idx_order_payment_status_released` (`status`, `stock_released`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单支付主表（一个订单号一行）';

-- 建议索引（如已存在同名索引请跳过；表名/字段名按你的实际库结构核对）
-- ALTER TABLE `orders` ADD INDEX `idx_orders_order_id` (`order_id`), ADD INDEX `idx_orders_user_id` (`user_id`);

-- ============================================================================
-- 2. 密码哈希升级为 BCrypt（必须执行，否则 60 字符的 BCrypt 哈希可能写不进旧列）
--    登录时仍兼容旧的 MD5(密码+盐)，校验成功后会原地升级为 BCrypt。
-- ============================================================================
-- 在 store_user 库执行：
--   USE store_user;
--   ALTER TABLE `user` MODIFY COLUMN `password` VARCHAR(100) NOT NULL;
--
-- 在 store_admin 库执行：
--   USE store_admin;
--   ALTER TABLE `admin_user` MODIFY COLUMN `user_password` VARCHAR(100) NOT NULL;

-- ============================================================================
-- 3. 建议补充的唯一约束（先清理历史重复数据再执行！）
--    仅加代码侧校验无法彻底解决并发重复购物车/收藏行，需要数据库唯一索引兜底。
-- ============================================================================
-- 在 store_cart 库执行：
--   ALTER TABLE `cart` ADD UNIQUE KEY `uk_cart_user_product` (`user_id`, `product_id`);
--
-- 在 store_collect 库执行（收藏表名按 Collect 实体默认为 collect）：
--   ALTER TABLE `collect` ADD UNIQUE KEY `uk_collect_user_product` (`user_id`, `product_id`);

-- ============================================================================
-- 4. 运行期数据修复提示（不会自动执行）
--    - 上线新订单流程前，清空 RabbitMQ 中旧队列 sub.queue、clear.queue（旧消息格式不再被消费）；
--      新流程使用 clear.queue.v2。
--    - 旧订单没有 order_payment 记录，/order/list 仍会返回它们（pay_status 为空），属正常兼容行为。
--    - 历史 user/admin_user 密码列长度不足时先执行第 2 节，否则首次登录升级哈希会报 Data too long。
-- ============================================================================
