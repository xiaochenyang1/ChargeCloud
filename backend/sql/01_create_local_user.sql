-- 可选的本机开发账号，需 MySQL 8.0.18 或以上版本。
-- 首次执行时 MySQL 返回生成的密码，作为业务服务的 DB_PASSWORD。
CREATE USER IF NOT EXISTS 'star_charge'@'localhost' IDENTIFIED BY RANDOM PASSWORD;
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
    ON star_charge.* TO 'star_charge'@'localhost';
