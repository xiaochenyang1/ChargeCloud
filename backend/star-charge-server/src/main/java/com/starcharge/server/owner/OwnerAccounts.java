package com.starcharge.server.owner;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.owner.OwnerController.Purpose;
import com.starcharge.server.security.OwnerTokens;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OwnerAccounts {
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder hashes;
    private final OwnerTokens tokens;
    private final OwnerSms sms;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final String dummy;

    OwnerAccounts(JdbcTemplate db, BCryptPasswordEncoder hashes, OwnerTokens tokens, OwnerSms sms, Clock clock) {
        this.db = db; this.hashes = hashes; this.tokens = tokens; this.sms = sms; this.clock = clock;
        dummy = hashes.encode("unused-password-check");
    }

    @Transactional
    public void sendCode(String phone, Purpose purpose, String source) {
        long now = clock.instant().getEpochSecond();
        reserveQuota("ip:" + source, now, 3600, 30);
        reserveQuota("phone:" + phone, now, 86400, 10);
        db.update("INSERT INTO owner_sms_challenge (phone,purpose) VALUES (?,?) ON DUPLICATE KEY UPDATE phone=VALUES(phone)", phone, purpose.name());
        long last = db.queryForObject("SELECT sent_at FROM owner_sms_challenge WHERE phone=? AND purpose=? FOR UPDATE", Long.class, phone, purpose.name());
        if (now - last < 60) throw tooFrequent();
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
        db.update("UPDATE owner_sms_challenge SET code_hash=?,sent_at=?,attempts=0 WHERE phone=? AND purpose=?", hashes.encode(code), now, phone, purpose.name());
        sms.deliver(phone, purpose, code);
    }

    private void reserveQuota(String key, long now, long window, int max) {
        db.update("INSERT INTO owner_sms_quota (source_key) VALUES (?) ON DUPLICATE KEY UPDATE source_key=VALUES(source_key)", key);
        int ok = db.update("UPDATE owner_sms_quota SET sent_count=CASE WHEN window_start<=? THEN 1 ELSE sent_count+1 END," +
                "window_start=CASE WHEN window_start<=? THEN ? ELSE window_start END WHERE source_key=? AND (window_start<=? OR sent_count<?)",
                now-window, now-window, now, key, now-window, max);
        if (ok == 0) throw tooFrequent();
    }
    private static AdminProblem tooFrequent() { return new AdminProblem(HttpStatus.TOO_MANY_REQUESTS, "SMS_THROTTLED", "验证码请求过于频繁，请稍后重试"); }

    // Authentication failures commit the consumed attempt. Delivery or database failures roll back.
    static class InvalidCredentials extends AdminProblem {
        InvalidCredentials() { super(HttpStatus.UNAUTHORIZED, "OWNER_LOGIN_FAILED", "手机号、密码或验证码无效，或账号暂不可用"); }
    }
    private void consume(String phone, Purpose purpose, String code) {
        List<String> rows = db.queryForList("SELECT code_hash FROM owner_sms_challenge WHERE phone=? AND purpose=? AND code_hash IS NOT NULL " +
                "AND attempts<5 AND sent_at>? FOR UPDATE", String.class, phone, purpose.name(), clock.instant().getEpochSecond()-300);
        if (rows.isEmpty()) throw new InvalidCredentials();
        if (!hashes.matches(code, rows.get(0))) {
            db.update("UPDATE owner_sms_challenge SET attempts=attempts+1 WHERE phone=? AND purpose=?", phone, purpose.name());
            throw new InvalidCredentials();
        }
        db.update("UPDATE owner_sms_challenge SET code_hash=NULL WHERE phone=? AND purpose=?", phone, purpose.name());
    }

    @Transactional(noRollbackFor = InvalidCredentials.class)
    public String register(String phone, String password, String code) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "密码最多 72 个 UTF-8 字节");
        consume(phone, Purpose.REGISTER, code);
        try { db.update("INSERT INTO charge_owner (phone,password_hash) VALUES (?,?)", phone, hashes.encode(password)); }
        catch (DuplicateKeyException e) { throw new AdminProblem(HttpStatus.CONFLICT, "PHONE_REGISTERED", "该手机号已经注册"); }
        return tokens.issue(db.queryForObject("SELECT id FROM charge_owner WHERE phone=?", Long.class, phone));
    }

    @Transactional(noRollbackFor = InvalidCredentials.class)
    public String codeLogin(String phone, String code) {
        consume(phone, Purpose.LOGIN, code);
        List<Long> ids = db.queryForList("SELECT id FROM charge_owner WHERE phone=? AND enabled=TRUE", Long.class, phone);
        if (ids.isEmpty()) throw new InvalidCredentials();
        return tokens.issue(ids.get(0));
    }

    @Transactional(noRollbackFor = InvalidCredentials.class)
    public String passwordLogin(String phone, String password) {
        List<Account> rows = db.query("SELECT id,password_hash,failures,locked_until,enabled FROM charge_owner WHERE phone=? FOR UPDATE",
                (rs,n) -> new Account(rs.getLong(1),rs.getString(2),rs.getInt(3),rs.getLong(4),rs.getBoolean(5)), phone);
        Account a = rows.isEmpty() ? null : rows.get(0);
        long now = clock.instant().getEpochSecond();
        boolean eligible = a != null && a.enabled && a.lockedUntil <= now;
        boolean matches = password.getBytes(StandardCharsets.UTF_8).length <= 72 && hashes.matches(password, eligible ? a.hash : dummy);
        if (!eligible) throw new InvalidCredentials();
        if (!matches) {
            int count = (a.lockedUntil == 0 ? a.failures : 0) + 1;
            db.update("UPDATE charge_owner SET failures=?,locked_until=? WHERE id=?", count, count>=5 ? now+900 : 0, a.id);
            throw new InvalidCredentials();
        }
        db.update("UPDATE charge_owner SET failures=0,locked_until=0 WHERE id=?", a.id);
        return tokens.issue(a.id);
    }

    public OwnerInfo me(long id) {
        List<OwnerInfo> rows = db.query("SELECT id,phone FROM charge_owner WHERE id=? AND enabled=TRUE", (rs,n) -> new OwnerInfo(rs.getString(1),rs.getString(2)), id);
        if (rows.isEmpty()) throw new InvalidCredentials();
        return rows.get(0);
    }
    public static class OwnerInfo {
        public final String id, maskedPhone;
        OwnerInfo(String id, String phone) { this.id = id; maskedPhone = phone.substring(0,3) + "****" + phone.substring(7); }
    }
    private static class Account {
        final long id, lockedUntil;
        final String hash;
        final int failures;
        final boolean enabled;
        Account(long id,String hash,int failures,long lockedUntil,boolean enabled) {
            this.id=id; this.hash=hash; this.failures=failures; this.lockedUntil=lockedUntil; this.enabled=enabled;
        }
    }
}
