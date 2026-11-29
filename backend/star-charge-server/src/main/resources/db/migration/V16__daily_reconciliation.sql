-- 渠道确认时间与本地入账时间分别保留。旧流水可由渠道日账单确定归属日。
ALTER TABLE payment_record ADD COLUMN channel_ms BIGINT NULL;
ALTER TABLE refund_record ADD COLUMN channel_ms BIGINT NULL;
CREATE TABLE finance_statement (
    tenant_id BIGINT NOT NULL,
    bill_day DATE NOT NULL,
    revision INT NOT NULL,
    file_digest CHAR(64) NOT NULL,
    imported_by BIGINT NOT NULL,
    imported_ms BIGINT NOT NULL,
    PRIMARY KEY (tenant_id,bill_day),
    FOREIGN KEY (tenant_id) REFERENCES operator_tenant(id),
    FOREIGN KEY (imported_by) REFERENCES sys_admin(id)
);
CREATE TABLE finance_statement_line (
    tenant_id BIGINT NOT NULL,
    bill_day DATE NOT NULL,
    entry_kind VARCHAR(8) NOT NULL,
    entry_no VARCHAR(64) NOT NULL,
    payment_no VARCHAR(64) NOT NULL,
    trade_no VARCHAR(64) NOT NULL,
    amount DECIMAL(24,2) NOT NULL,
    channel_state VARCHAR(32) NOT NULL,
    completed_ms BIGINT NOT NULL,
    PRIMARY KEY (tenant_id,entry_kind,entry_no),
    FOREIGN KEY (tenant_id,bill_day) REFERENCES finance_statement(tenant_id,bill_day)
);
CREATE INDEX idx_finance_statement_lines ON finance_statement_line(tenant_id,bill_day);
CREATE TABLE finance_difference_review (
    tenant_id BIGINT NOT NULL,
    bill_day DATE NOT NULL,
    entry_kind VARCHAR(8) NOT NULL,
    entry_no VARCHAR(64) NOT NULL,
    evidence_hash CHAR(64) NOT NULL,
    evidence_json TEXT NOT NULL,
    note VARCHAR(200) NOT NULL,
    actor_id BIGINT NOT NULL,
    reviewed_ms BIGINT NOT NULL,
    PRIMARY KEY (tenant_id,bill_day,entry_kind,entry_no,evidence_hash),
    FOREIGN KEY (tenant_id,bill_day) REFERENCES finance_statement(tenant_id,bill_day),
    FOREIGN KEY (actor_id) REFERENCES sys_admin(id)
);
