CREATE TABLE member_point_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    purchase_id BIGINT NOT NULL,
    payment_no CHAR(32) UNIQUE,
    refund_no CHAR(32) UNIQUE,
    points_delta DECIMAL(24,0) NOT NULL,
    recorded_ms BIGINT NOT NULL,
    FOREIGN KEY (purchase_id) REFERENCES member_purchase(id),
    FOREIGN KEY (payment_no) REFERENCES payment_record(payment_no),
    FOREIGN KEY (refund_no) REFERENCES refund_record(refund_no),
    CONSTRAINT ck_member_point_source CHECK (
        (payment_no IS NOT NULL AND refund_no IS NULL AND points_delta > 0)
        OR (payment_no IS NULL AND refund_no IS NOT NULL AND points_delta < 0)
    )
);
CREATE INDEX idx_point_purchase ON member_point_entry(purchase_id,id);
