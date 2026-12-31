-- ============================================================================
-- ⚠️ 危险操作：永久删除本项目的 8 个数据库及其全部数据！
-- 仅在以下场景使用：你想丢弃现有演示库，按 sql/init_full.sql 完全重建。
-- 不会影响 MySQL 实例里的其他数据库。
-- ============================================================================
DROP DATABASE IF EXISTS `store_user`;
DROP DATABASE IF EXISTS `store_product`;
DROP DATABASE IF EXISTS `store_order`;
DROP DATABASE IF EXISTS `store_cart`;
DROP DATABASE IF EXISTS `store_collect`;
DROP DATABASE IF EXISTS `store_category`;
DROP DATABASE IF EXISTS `store_carousel`;
DROP DATABASE IF EXISTS `store_admin`;
