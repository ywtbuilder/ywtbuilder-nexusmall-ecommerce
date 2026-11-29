-- Mark orders created with transactional stock and benefit reservations.
CREATE TABLE IF NOT EXISTS oms_checkout (
    order_id BIGINT PRIMARY KEY,
    member_id BIGINT NOT NULL,
    request_key VARCHAR(64),
    UNIQUE KEY uk_checkout_request (member_id, request_key)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sms_flash_allocation (
    order_id BIGINT NOT NULL,
    relation_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    quantity INT NOT NULL,
    PRIMARY KEY (order_id, relation_id),
    KEY ix_flash_member (member_id, relation_id)
) ENGINE=InnoDB;

INSERT INTO ums_integration_consume_setting (id, deduction_per_amount, max_percent_per_order, use_unit, coupon_status)
SELECT 1, 100, 50, 100, 0 WHERE NOT EXISTS (SELECT 1 FROM ums_integration_consume_setting);
