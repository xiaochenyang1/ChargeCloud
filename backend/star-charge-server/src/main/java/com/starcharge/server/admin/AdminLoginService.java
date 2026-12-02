package com.starcharge.server.admin;

import com.starcharge.server.security.AdminTokens;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminLoginService {
    private static final int MAX_FAILURES = 5;
    private static final int LOCK_SECONDS = 900;
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder passwords;
    private final AdminTokens tokens;
    private final OperatorLoginAudit audit;
    private final String dummyHash;

    public AdminLoginService(JdbcTemplate db, BCryptPasswordEncoder passwords, AdminTokens tokens, OperatorLoginAudit audit) {
        this.db = db;
        this.passwords = passwords;
        this.tokens = tokens;
        this.audit = audit;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public String login(String username, String password) {
        List<Account> accounts = db.query(
                "SELECT id, username, password_hash, enabled, failed_attempts, locked_until, auth_version FROM sys_admin " +
                "WHERE username = ? FOR UPDATE",
                (rs, row) -> new Account(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"), rs.getBoolean("enabled"),
                        rs.getInt("failed_attempts"), rs.getTimestamp("locked_until"), rs.getLong("auth_version")), username);
        Account account = accounts.isEmpty() ? null : accounts.get(0);
        Instant now = Instant.now();
        boolean eligible = account != null && account.enabled &&
                (account.lockedUntil == null || !account.lockedUntil.toInstant().isAfter(now));
        boolean matches = password.getBytes(StandardCharsets.UTF_8).length <= 72 &&
                passwords.matches(password, eligible ? account.hash : dummyHash);
        boolean success = eligible && matches;
        if (eligible) {
            int failures = success ? 0 : (account.lockedUntil == null ? account.failures : 0) + 1;
            Timestamp until = failures >= MAX_FAILURES ? Timestamp.from(now.plusSeconds(LOCK_SECONDS)) : null;
            db.update("UPDATE sys_admin SET failed_attempts = ?, locked_until = ? WHERE id = ?",
                    failures, until, account.id);
        }
        audit.record(account == null ? username : account.username, success, now, account == null ? null : account.id);
        return success ? tokens.issue(account.id, account.authVersion) : null;
    }

    private static final class Account {
        final long id;
        final String username;
        final String hash;
        final boolean enabled;
        final int failures;
        final Timestamp lockedUntil;
        final long authVersion;

        Account(long id, String username, String hash, boolean enabled, int failures, Timestamp lockedUntil, long authVersion) {
            this.id = id;
            this.username = username;
            this.hash = hash;
            this.enabled = enabled;
            this.failures = failures;
            this.lockedUntil = lockedUntil;
            this.authVersion = authVersion;
        }
    }
}
