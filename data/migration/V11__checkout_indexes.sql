-- Index checkout line lookups and pending-order sweeps on new and upgraded databases.
SET @ddl := IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='oms_order_item' AND index_name='idx_checkout_order_item'
), 'SELECT 1', 'ALTER TABLE oms_order_item ADD INDEX idx_checkout_order_item (order_id, id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='oms_cart_item' AND index_name='idx_checkout_member_cart'
), 'SELECT 1', 'ALTER TABLE oms_cart_item ADD INDEX idx_checkout_member_cart (member_id, delete_status, product_id, product_sku_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='sms_flash_promotion_product_relation' AND index_name='idx_checkout_flash_product'
), 'SELECT 1', 'ALTER TABLE sms_flash_promotion_product_relation ADD INDEX idx_checkout_flash_product (product_id, flash_promotion_id, flash_promotion_session_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='oms_order' AND index_name='idx_checkout_pending'
), 'SELECT 1', 'ALTER TABLE oms_order ADD INDEX idx_checkout_pending (status, create_time, id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='pms_product_full_reduction' AND index_name='idx_checkout_full_reduction'
), 'SELECT 1', 'ALTER TABLE pms_product_full_reduction ADD INDEX idx_checkout_full_reduction (product_id, full_price)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='pms_product_ladder' AND index_name='idx_checkout_ladder'
), 'SELECT 1', 'ALTER TABLE pms_product_ladder ADD INDEX idx_checkout_ladder (product_id, count)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='pms_member_price' AND index_name='idx_checkout_member_price'
), 'SELECT 1', 'ALTER TABLE pms_member_price ADD INDEX idx_checkout_member_price (product_id, member_level_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
