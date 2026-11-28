-- 以有建库权限的 MySQL 账号执行。业务表由服务启动时的 Flyway 迁移创建。
CREATE DATABASE IF NOT EXISTS star_charge
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;
