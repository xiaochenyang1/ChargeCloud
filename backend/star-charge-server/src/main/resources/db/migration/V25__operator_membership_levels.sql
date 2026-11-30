CREATE TABLE member_level_version (
    tenant_id BIGINT NOT NULL,
    revision INT NOT NULL,
    request_id CHAR(36) NOT NULL,
    level_count INT NOT NULL,
    published_ms BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, revision),
    UNIQUE (tenant_id, request_id),
    FOREIGN KEY (tenant_id) REFERENCES operator_tenant(id),
    CHECK (revision > 0 AND level_count BETWEEN 0 AND 20)
);

CREATE TABLE member_level_definition (
    tenant_id BIGINT NOT NULL,
    revision INT NOT NULL,
    position_no INT NOT NULL,
    name VARCHAR(32) NOT NULL,
    min_growth INT NOT NULL,
    description VARCHAR(200) NOT NULL,
    PRIMARY KEY (tenant_id, revision, position_no),
    UNIQUE (tenant_id, revision, min_growth),
    FOREIGN KEY (tenant_id, revision) REFERENCES member_level_version(tenant_id, revision),
    CHECK (position_no BETWEEN 1 AND 20 AND min_growth BETWEEN 0 AND 1000000000),
    CHECK ((position_no = 1 AND min_growth = 0) OR (position_no > 1 AND min_growth > 0))
);
