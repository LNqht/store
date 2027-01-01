-- ============================================================================
-- 在线修复（不重置数据库）：让轮播图的文案/跳转与图片实际内容一致
-- 适用：已经导入过旧版 init_full.sql 的库（例如 VM 上正在运行的环境）。
-- 全新部署不需要执行本文件（init_full.sql 已更新为修正后的内容）。
--
-- 图片实际内容：
--   cms_1.jpg = Redmi Note 8        6GB+64GB  ¥999
--   cms_2.jpg = Redmi Note 8 Pro    6GB+64GB  ¥1199
--   cms_4.jpg = 米家互联网洗烘一体机 10kg     ¥1999
-- ============================================================================

-- 重要：用 mysql 命令行手工执行时，中文必须走 utf8mb4 连接，否则会被双重编码成乱码
SET NAMES utf8mb4;

USE `store_carousel`;

UPDATE `carousel`
   SET `img_path` = '/public/imgs/cms_1.jpg',
       `describes` = 'Redmi Note 8 · 6GB+64GB 闪降 100 元',
       `product_id` = 6,
       `priority` = 3
 WHERE `carousel_id` = 1;

UPDATE `carousel`
   SET `img_path` = '/public/imgs/cms_2.jpg',
       `describes` = 'Redmi Note 8 Pro · 6400 万四摄',
       `product_id` = 15,
       `priority` = 2
 WHERE `carousel_id` = 2;

UPDATE `carousel`
   SET `img_path` = '/public/imgs/cms_4.jpg',
       `describes` = '米家洗烘一体机 10kg · 到手 ¥1999',
       `product_id` = 9,
       `priority` = 1
 WHERE `carousel_id` = 3;

USE `store_product`;

-- 9 号商品改名，与 cms_4 图片上的“米家互联网洗烘一体机 10kg”一致
UPDATE `product`
   SET `product_name` = '米家洗烘一体机 10kg',
       `product_title` = '洗烘一体 | 10kg 大容量'
 WHERE `product_id` = 9;

-- 新增 Redmi Note 8 Pro（供 cms_2 轮播点击跳转；图片为仓库自带 Redmi-Note8-pro.png）
INSERT IGNORE INTO `product`
  (`product_id`, `product_name`, `category_id`, `product_title`, `product_intro`, `product_picture`,
   `product_price`, `product_selling_price`, `product_num`, `product_sales`)
VALUES
  (15, 'Redmi Note 8 Pro', '1', '6400 万四摄 | 液冷游戏芯',
       'Redmi Note 8 Pro 手机，6GB+128GB 示例配置；演示数据。',
       '/public/imgs/phone/Redmi-Note8-pro.png', 1399.00, 1199.00, 200, 141);

-- 校验
SELECT `carousel_id`, `describes`, `product_id`, `priority` FROM `store_carousel`.`carousel` ORDER BY `carousel_id`;
SELECT `product_id`, `product_name`, `product_selling_price` FROM `store_product`.`product`
 WHERE `product_id` IN (6, 9, 15);
