-- ============================================================================
-- B2C Cloud Store 数据库全量初始化脚本（重建版，2026-12-31）
--
-- 适用场景：全新的 MySQL 实例（推荐 MySQL 8.0）。
-- 内容：创建 8 个 store_* 数据库、全部数据表、索引，并写入一套演示数据。
-- 说明：已包含此前 hardening.sql 的全部结构（order_payment 表、密码列加宽等），
--       全新初始化时只需要执行本文件，无需再执行 sql/hardening.sql。
--
-- 导入方式（任选其一）：
--   1) Navicat：连接 MySQL -> 右键连接 -> 运行 SQL 文件 -> 选择本文件
--   2) PowerShell：. .\scripts\init-db.ps1
--   3) 命令行：mysql -u root -p --default-character-set=utf8mb4 < sql/init_full.sql
--
-- 演示账号（仅供本地演示，上线前必须修改或删除）：
--   后台管理员：admin123 / admin123（后台登录页默认值就是这一对）
--   消费者：alice / Alice@123456 、 bob / Bob@123456
--   密码字段写入的是历史 MD5(密码+固定盐)，登录成功后代码会自动升级为 BCrypt。
--
-- 注意：本脚本使用 CREATE ... IF NOT EXISTS 与 INSERT IGNORE，不会删除已有数据；
--       如果要在旧库上彻底重建，请先执行 sql/reset_databases.sql（会清空 8 个库！）。
-- ============================================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

CREATE DATABASE IF NOT EXISTS `store_user`     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS `store_product`  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS `store_order`    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS `store_cart`     DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS `store_collect`  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS `store_category` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS `store_carousel` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS `store_admin`    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

-- ============================================================================
-- 1. store_user：用户 + 收货地址
-- ============================================================================
USE `store_user`;

CREATE TABLE IF NOT EXISTS `user` (
  `user_id` INT NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  `user_name` VARCHAR(100) NOT NULL COMMENT '登录账号',
  `password` VARCHAR(100) NOT NULL COMMENT '密码哈希（BCrypt 60 字符；兼容历史 MD5）',
  `user_phonenumber` VARCHAR(50) DEFAULT NULL COMMENT '手机号',
  PRIMARY KEY (`user_id`),
  UNIQUE KEY `uk_user_name` (`user_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='消费者用户表';

CREATE TABLE IF NOT EXISTS `address` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '地址ID',
  `address` VARCHAR(500) NOT NULL COMMENT '详细地址',
  `linkman` VARCHAR(100) NOT NULL COMMENT '收货人',
  `phone` VARCHAR(50) NOT NULL COMMENT '联系电话',
  `user_id` INT NOT NULL COMMENT '所属用户ID',
  PRIMARY KEY (`id`),
  KEY `idx_address_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='收货地址表';

-- ============================================================================
-- 2. store_product：商品 + 商品详情图片
--    注意：Product 实体中 categoryId 为 String，所以 category_id 使用 VARCHAR。
-- ============================================================================
USE `store_product`;

CREATE TABLE IF NOT EXISTS `product` (
  `product_id` INT NOT NULL AUTO_INCREMENT COMMENT '商品ID',
  `product_name` VARCHAR(255) NOT NULL COMMENT '商品名称',
  `category_id` VARCHAR(32) NOT NULL COMMENT '所属分类ID（关联 store_category.category.category_id）',
  `product_title` VARCHAR(255) DEFAULT NULL COMMENT '商品标题/卖点',
  `product_intro` TEXT COMMENT '商品描述',
  `product_picture` VARCHAR(500) DEFAULT NULL COMMENT '商品主图路径',
  `product_price` DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '市场价',
  `product_selling_price` DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '商城售价',
  `product_num` INT NOT NULL DEFAULT 0 COMMENT '库存数量',
  `product_sales` INT NOT NULL DEFAULT 0 COMMENT '已售数量',
  PRIMARY KEY (`product_id`),
  KEY `idx_product_category` (`category_id`),
  KEY `idx_product_sales` (`product_sales`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='商品表';

CREATE TABLE IF NOT EXISTS `product_picture` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '图片ID',
  `product_id` INT NOT NULL COMMENT '商品ID',
  `product_picture` VARCHAR(500) NOT NULL COMMENT '详情图片路径',
  `intro` VARCHAR(500) DEFAULT NULL COMMENT '图片说明',
  PRIMARY KEY (`id`),
  KEY `idx_picture_product_id` (`product_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='商品详情图片表';

-- ============================================================================
-- 3. store_order：订单明细（一个商品一行）+ 新增的订单支付主表
-- ============================================================================
USE `store_order`;

CREATE TABLE IF NOT EXISTS `orders` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '行主键',
  `order_id` BIGINT NOT NULL COMMENT '业务订单号（同一订单多个商品共享）',
  `user_id` INT NOT NULL COMMENT '下单用户ID',
  `product_id` INT NOT NULL COMMENT '商品ID',
  `product_num` INT NOT NULL COMMENT '购买数量',
  `product_price` DECIMAL(10,2) NOT NULL COMMENT '成交单价',
  `order_time` BIGINT NOT NULL COMMENT '下单时间（毫秒时间戳）',
  PRIMARY KEY (`id`),
  KEY `idx_orders_order_id` (`order_id`),
  KEY `idx_orders_user_id` (`user_id`),
  KEY `idx_orders_product_id` (`product_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='订单明细表';

CREATE TABLE IF NOT EXISTS `order_payment` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `order_id` BIGINT NOT NULL COMMENT '业务订单号（orders.order_id）',
  `user_id` INT NOT NULL COMMENT '下单用户ID',
  `total_amount` DECIMAL(12,2) NOT NULL COMMENT '订单总金额（服务端计算）',
  `status` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待支付 / PAID-已支付 / CANCELLED-已取消',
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='订单支付主表（一个订单号一行）';

-- ============================================================================
-- 4. store_cart：购物车
-- ============================================================================
USE `store_cart`;

CREATE TABLE IF NOT EXISTS `cart` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '购物车行ID',
  `user_id` INT NOT NULL COMMENT '用户ID',
  `product_id` INT NOT NULL COMMENT '商品ID',
  `num` INT NOT NULL DEFAULT 1 COMMENT '数量',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cart_user_product` (`user_id`, `product_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='购物车表';

-- ============================================================================
-- 5. store_collect：收藏
-- ============================================================================
USE `store_collect`;

CREATE TABLE IF NOT EXISTS `collect` (
  `id` INT NOT NULL AUTO_INCREMENT COMMENT '收藏行ID',
  `user_id` INT NOT NULL COMMENT '用户ID',
  `product_id` INT NOT NULL COMMENT '商品ID',
  `collect_time` BIGINT NOT NULL COMMENT '收藏时间（毫秒时间戳）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_collect_user_product` (`user_id`, `product_id`),
  KEY `idx_collect_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='收藏表';

-- ============================================================================
-- 6. store_category：商品分类
-- ============================================================================
USE `store_category`;

CREATE TABLE IF NOT EXISTS `category` (
  `category_id` INT NOT NULL AUTO_INCREMENT COMMENT '分类ID',
  `category_name` VARCHAR(64) NOT NULL COMMENT '分类名称',
  PRIMARY KEY (`category_id`),
  UNIQUE KEY `uk_category_name` (`category_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='商品分类表';

-- ============================================================================
-- 7. store_carousel：首页轮播图
-- ============================================================================
USE `store_carousel`;

CREATE TABLE IF NOT EXISTS `carousel` (
  `carousel_id` INT NOT NULL AUTO_INCREMENT COMMENT '轮播图ID',
  `img_path` VARCHAR(500) NOT NULL COMMENT '图片路径',
  `describes` VARCHAR(500) DEFAULT NULL COMMENT '描述文字',
  `product_id` INT DEFAULT NULL COMMENT '关联商品ID',
  `priority` INT NOT NULL DEFAULT 0 COMMENT '优先级（越大越靠前）',
  PRIMARY KEY (`carousel_id`),
  KEY `idx_carousel_priority` (`priority`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='首页轮播图表';

-- ============================================================================
-- 8. store_admin：后台管理员
-- ============================================================================
USE `store_admin`;

CREATE TABLE IF NOT EXISTS `admin_user` (
  `user_id` INT NOT NULL AUTO_INCREMENT COMMENT '管理员ID',
  `user_name` VARCHAR(100) NOT NULL COMMENT '管理员昵称/姓名',
  `user_account` VARCHAR(100) NOT NULL COMMENT '登录账号',
  `user_password` VARCHAR(100) NOT NULL COMMENT '密码哈希（BCrypt；兼容历史 MD5）',
  `user_phone` VARCHAR(50) DEFAULT NULL COMMENT '联系电话',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `user_role` INT NOT NULL DEFAULT 1 COMMENT '角色（1-管理员）',
  PRIMARY KEY (`user_id`),
  UNIQUE KEY `uk_admin_user_account` (`user_account`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='后台管理员表';

-- ============================================================================
-- 9. 演示数据（INSERT IGNORE：重复执行不会报错、不会覆盖已有相同主键数据）
--    商品图片均对应 store-static-oss 中真实存在的 /public/imgs/... 文件。
-- ============================================================================
USE `store_user`;

INSERT IGNORE INTO `user` (`user_id`, `user_name`, `password`, `user_phonenumber`) VALUES
  (1, 'alice', 'A8E823374C87A1B124B663CC4247F622', '13800000001'),
  (2, 'bob',   '637242EDF74A6784856A8CC9624F4CBB', '13800000002');

INSERT IGNORE INTO `address` (`id`, `address`, `linkman`, `phone`, `user_id`) VALUES
  (1, '北京市朝阳区示例路 1 号 101 室', '张三', '13800000001', 1),
  (2, '上海市浦东新区示例大道 88 号 202 室', '李四', '13800000002', 2);

USE `store_category`;

INSERT IGNORE INTO `category` (`category_id`, `category_name`) VALUES
  (1, '手机'),
  (2, '电脑'),
  (3, '家电'),
  (4, '配件');

USE `store_product`;

INSERT IGNORE INTO `product`
  (`product_id`, `product_name`, `category_id`, `product_title`, `product_intro`, `product_picture`,
   `product_price`, `product_selling_price`, `product_num`, `product_sales`) VALUES
  (1,  '华为 Pura 70', '1', '超高速风驰闪拍 | 第二代昆仑玻璃',
       '华为 Pura 70 手机，12GB+256GB 示例配置；演示数据，参数与价格仅供学习使用。',
       '/public/imgs/phone/HUAWEIPura70.jpg', 5999.00, 5499.00, 120, 88),
  (2,  '华为 Pura 70 Pro', '1', '影像旗舰 | 鸿蒙系统',
       '华为 Pura 70 Pro 手机，12GB+512GB 示例配置；演示数据。',
       '/public/imgs/phone/HUAWEIPura70Pro.jpg', 6999.00, 6499.00, 80, 56),
  (3,  'iQOO Neo9', '1', '双芯性能旗舰 | 120W 快充',
       'iQOO Neo9 手机，16GB+256GB 示例配置；演示数据。',
       '/public/imgs/phone/IQOONeo9.jpg', 2599.00, 2299.00, 200, 173),
  (4,  'iQOO Neo9 Pro', '1', '天玑旗舰 | 电竞屏',
       'iQOO Neo9 Pro 手机，12GB+512GB 示例配置；演示数据。',
       '/public/imgs/phone/IQOONeo9Pro.jpg', 3299.00, 2999.00, 150, 91),
  (5,  'Redmi K30 5G', '1', '双模 5G | 120Hz 流速屏',
       'Redmi K30 5G 手机，8GB+128GB 示例配置；演示数据。',
       '/public/imgs/phone/Redmi-k30-5G.png', 2299.00, 1999.00, 100, 67),
  (6,  'Redmi Note 8', '1', '4800 万全场景四摄',
       'Redmi Note 8 手机，6GB+128GB 示例配置；演示数据。',
       '/public/imgs/phone/Redmi-Note8.png', 1199.00, 999.00, 300, 255),
  (7,  '小米电视 4A 32 英寸', '3', '高清智能电视 | 海量内容',
       '小米电视 4A 32 英寸，1GB+4GB 示例配置；演示数据。',
       '/public/imgs/appliance/MiTv-4A-32.png', 1199.00, 999.00, 60, 42),
  (8,  '小米电视 4A 65 英寸', '3', '4K 超高清 | 人工智能语音',
       '小米电视 4A 65 英寸，2GB+8GB 示例配置；演示数据。',
       '/public/imgs/appliance/MiTv-4A-65.png', 2999.00, 2699.00, 40, 21),
  (9,  '米家洗烘一体机 10kg', '3', '洗烘一体 | 10kg 大容量',
       '米家互联网洗烘一体机 10kg 演示商品，参数仅供学习使用。',
       '/public/imgs/appliance/Washer-Pro-10.png', 2299.00, 1999.00, 30, 12),
  (10, '米家空调 F3W1', '3', '新一级能效 | 智能控温',
       '米家空调 F3W1 演示商品，参数仅供学习使用。',
       '/public/imgs/appliance/AirCondition-F3W1.png', 2699.00, 2399.00, 35, 9),
  (11, '小米移动电源 10000mAh', '4', '双向快充 | 轻薄便携',
       '小米移动电源 10000mAh 演示商品。',
       '/public/imgs/accessory/charger-10000mAh.png', 89.00, 69.00, 500, 420),
  (12, '小米 60W 充电器', '4', '60W 快充 | 智能输出',
       '小米 60W 充电器演示商品。',
       '/public/imgs/accessory/charger-60w.png', 99.00, 79.00, 300, 180),
  (13, '小米 9 保护壳', '4', '防摔防刮 | 亲肤手感',
       '小米 9 保护壳演示商品。',
       '/public/imgs/accessory/protectingShell-Mi-9.png', 39.00, 29.00, 400, 310),
  (14, '小米 CC9 钢化膜', '4', '全屏覆盖 | 防指纹',
       '小米 CC9 钢化膜演示商品。',
       '/public/imgs/accessory/protectingMen-Mi-CC9.png', 49.00, 35.00, 250, 130),
  (15, 'Redmi Note 8 Pro', '1', '6400 万四摄 | 液冷游戏芯',
       'Redmi Note 8 Pro 手机，6GB+128GB 示例配置；演示数据。',
       '/public/imgs/phone/Redmi-Note8-pro.png', 1399.00, 1199.00, 200, 141);

INSERT IGNORE INTO `product_picture` (`id`, `product_id`, `product_picture`, `intro`) VALUES
  (1,  1, '/public/imgs/phone/picture/HUAWEI Pura 70-1.png', '商品详情图 1'),
  (2,  1, '/public/imgs/phone/picture/HUAWEI Pura 70-2.png', '商品详情图 2'),
  (3,  1, '/public/imgs/phone/picture/HUAWEI Pura 70-3.png', '商品详情图 3'),
  (4,  3, '/public/imgs/phone/picture/IQOONeo9-1.jpg', '商品详情图 1'),
  (5,  3, '/public/imgs/phone/picture/IQOONeo9-2.jpg', '商品详情图 2'),
  (6,  3, '/public/imgs/phone/picture/IQOONeo9-3.jpg', '商品详情图 3'),
  (7,  7, '/public/imgs/phone/picture/MiTv-4A-32-1.jpg', '商品详情图 1'),
  (8,  7, '/public/imgs/phone/picture/MiTv-4A-32-2.jpg', '商品详情图 2'),
  (9,  11, '/public/imgs/phone/picture/charger-10000mAh-1.jpg', '商品详情图 1'),
  (10, 11, '/public/imgs/phone/picture/charger-10000mAh-2.jpg', '商品详情图 2'),
  (11, 13, '/public/imgs/phone/picture/protectingShell-Mi-9-1.jpg', '商品详情图 1'),
  (12, 13, '/public/imgs/phone/picture/protectingShell-Mi-9-2.jpg', '商品详情图 2');

USE `store_carousel`;

-- 文案与跳转按图片实际内容对应：cms_1=Redmi Note 8，cms_2=Redmi Note 8 Pro，cms_4=米家洗烘一体机 10kg
INSERT IGNORE INTO `carousel` (`carousel_id`, `img_path`, `describes`, `product_id`, `priority`) VALUES
  (1, '/public/imgs/cms_1.jpg', 'Redmi Note 8 · 6GB+64GB 闪降 100 元', 6, 3),
  (2, '/public/imgs/cms_2.jpg', 'Redmi Note 8 Pro · 6400 万四摄',      15, 2),
  (3, '/public/imgs/cms_4.jpg', '米家洗烘一体机 10kg · 到手 ¥1999',      9, 1);

USE `store_order`;

-- 一笔已支付的历史订单（供订单列表 / AI 订单查询演示；created_at 不能太旧，否则会被超时任务误处理）
INSERT IGNORE INTO `orders`
  (`id`, `order_id`, `user_id`, `product_id`, `product_num`, `product_price`, `order_time`) VALUES
  (1, 20261231000001, 1, 1, 1, 5499.00, 1798718400000);

INSERT IGNORE INTO `order_payment`
  (`id`, `order_id`, `user_id`, `total_amount`, `status`, `idempotency_key`, `alipay_trade_no`,
   `stock_released`, `created_at`, `paid_at`, `closed_at`) VALUES
  (1, 20261231000001, 1, 5499.00, 'PAID', 'seed-demo-order-0001', 'SEED-DEMO-ALIPAY-20261231000001',
   1, '2026-12-31 20:00:00', '2026-12-31 20:01:00', NULL);

USE `store_cart`;

INSERT IGNORE INTO `cart` (`id`, `user_id`, `product_id`, `num`) VALUES
  (1, 1, 2, 1);

USE `store_collect`;

INSERT IGNORE INTO `collect` (`id`, `user_id`, `product_id`, `collect_time`) VALUES
  (1, 1, 3, 1798718400000);

USE `store_admin`;

-- 后台登录页默认填入 admin123 / admin123，可直接用于本地演示；请上线前修改。
INSERT IGNORE INTO `admin_user`
  (`user_id`, `user_name`, `user_account`, `user_password`, `user_phone`, `create_time`, `user_role`) VALUES
  (1, '超级管理员', 'admin123', '0532CD23C0816D6118D35323BFF58A52', '13800000000', NOW(), 1);

SET FOREIGN_KEY_CHECKS = 1;

-- ============================================================================
-- 10. 创建业务专用数据库账号 store_app（本地演示用；正式环境请修改密码）
--     说明：项目 pom 使用的 mysql-connector-java 5.1.47 对 MySQL 8 默认的
--     caching_sha2_password 支持较差，因此演示账号显式使用 mysql_native_password。
--     若你的 MySQL 版本不支持 mysql_native_password，请改为 IDENTIFIED BY，并升级驱动。
--     应用 .env 中应使用 MYSQL_USER=store_app / MYSQL_PASSWORD=Store@2027!Demo
-- ============================================================================
CREATE USER IF NOT EXISTS 'store_app'@'%' IDENTIFIED WITH mysql_native_password BY 'Store@2027!Demo';
ALTER USER 'store_app'@'%' IDENTIFIED WITH mysql_native_password BY 'Store@2027!Demo';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_user.*     TO 'store_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_product.*  TO 'store_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_order.*    TO 'store_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_cart.*     TO 'store_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_collect.*  TO 'store_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_category.* TO 'store_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_carousel.* TO 'store_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON store_admin.*    TO 'store_app'@'%';
FLUSH PRIVILEGES;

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
