-- ============================================================================
-- P2 增量迁移：商品评价 + 售后/退款申请
-- 导入方式（必须带 utf8mb4 连接，避免中文乱码）：
--   mysql --default-character-set=utf8mb4 -uroot -p < sql/fix_p2_features.sql
-- ============================================================================
SET NAMES utf8mb4;

-- ============================================================================
-- 9. P2 新增：商品评价 + 售后/退款申请（CREATE IF NOT EXISTS / INSERT IGNORE，可重复执行）
-- ============================================================================
USE `store_product`;

CREATE TABLE IF NOT EXISTS `product_review` (
  `review_id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '评价ID',
  `product_id` INT NOT NULL COMMENT '商品ID',
  `user_id` INT NOT NULL COMMENT '评价用户ID',
  `user_name` VARCHAR(100) DEFAULT NULL COMMENT '展示昵称（登录账号）',
  `order_id` BIGINT DEFAULT NULL COMMENT '关联的已支付订单号',
  `rating` TINYINT NOT NULL DEFAULT 5 COMMENT '评分 1~5 星',
  `content` VARCHAR(500) NOT NULL COMMENT '评价内容',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '评价时间',
  PRIMARY KEY (`review_id`),
  UNIQUE KEY `uk_review_product_user` (`product_id`, `user_id`),
  KEY `idx_review_product_time` (`product_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='商品评价表（仅购买并支付成功的用户可评价）';

INSERT IGNORE INTO `product_review` (`review_id`, `product_id`, `user_id`, `user_name`, `order_id`, `rating`, `content`, `created_at`) VALUES
  (1, 1, 101, '数码爱好者', NULL, 5, '拍照非常清晰，鸿蒙系统很流畅，续航一天没问题，非常满意。', '2026-12-20 10:15:00'),
  (2, 1, 102, 'bob', NULL, 4, '手机手感很好，做工精致，就是价格稍贵，物流很快。', '2026-12-22 14:30:00'),
  (3, 3, 103, '游戏玩家', NULL, 5, '打游戏帧率很稳，散热控制不错，充电也快。', '2026-12-23 09:05:00'),
  (4, 6, 104, 'alice', NULL, 5, '千元机里很有性价比，给长辈买的很合适，屏幕够大。', '2026-12-24 19:40:00'),
  (5, 9, 105, '居家达人', NULL, 5, '洗烘一体很方便，梅雨天再也不怕衣服不干了，静音效果不错。', '2026-12-25 11:20:00'),
  (6, 15, 102, 'bob', NULL, 4, '6400 万像素拍照不错，游戏运行流畅，机身稍微有点重。', '2026-12-26 16:00:00'),
  (7, 11, 106, '出差党', NULL, 5, '10000mAh 容量够用，能给手机充两次多，出门必带。', '2026-12-27 08:45:00');

USE `store_order`;

CREATE TABLE IF NOT EXISTS `order_refund` (
  `refund_id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '售后申请ID',
  `order_id` BIGINT NOT NULL COMMENT '订单号',
  `user_id` INT NOT NULL COMMENT '申请用户ID',
  `reason` VARCHAR(255) NOT NULL COMMENT '申请原因',
  `amount` DECIMAL(12,2) NOT NULL COMMENT '申请退款金额（取订单实付金额）',
  `status` VARCHAR(20) NOT NULL DEFAULT 'APPLIED' COMMENT 'APPLIED 处理中 / APPROVED 已同意 / REJECTED 已拒绝',
  `admin_remark` VARCHAR(255) DEFAULT NULL COMMENT '审核备注',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '申请时间',
  `audited_at` DATETIME DEFAULT NULL COMMENT '审核时间',
  PRIMARY KEY (`refund_id`),
  UNIQUE KEY `uk_refund_order` (`order_id`),
  KEY `idx_refund_user` (`user_id`),
  KEY `idx_refund_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='售后/退款申请表（审核通过后由人工在支付宝商户后台完成退款）';
