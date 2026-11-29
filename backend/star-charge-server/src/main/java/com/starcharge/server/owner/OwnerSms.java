package com.starcharge.server.owner;

import com.aliyuncs.DefaultAcsClient;
import com.aliyuncs.dysmsapi.model.v20170525.SendSmsRequest;
import com.aliyuncs.dysmsapi.model.v20170525.SendSmsResponse;
import com.aliyuncs.exceptions.ClientException;
import com.aliyuncs.profile.DefaultProfile;
import com.starcharge.server.admin.AdminProblem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

interface OwnerSms {
    void deliver(String phone, OwnerController.Purpose purpose, String code);
    static AdminProblem unavailable() {
        return new AdminProblem(HttpStatus.SERVICE_UNAVAILABLE, "SMS_UNAVAILABLE", "验证码暂时无法发送，请稍后重试");
    }
}

@Component
@Profile("!local-sms")
class AliyunOwnerSms implements OwnerSms {
    private final DefaultAcsClient client;
    private final String sign, template;
    AliyunOwnerSms(@Value("${SMS_ACCESS_KEY_ID:}") String key, @Value("${SMS_ACCESS_KEY_SECRET:}") String secret,
            @Value("${SMS_SIGN_NAME:}") String sign, @Value("${SMS_TEMPLATE_CODE:}") String template) {
        client = key.isEmpty() || secret.isEmpty() ? null : new DefaultAcsClient(DefaultProfile.getProfile("cn-hangzhou", key, secret));
        this.sign = sign;
        this.template = template;
    }
    public void deliver(String phone, OwnerController.Purpose purpose, String code) {
        if (client == null || sign.isEmpty() || template.isEmpty()) throw OwnerSms.unavailable();
        SendSmsRequest req = new SendSmsRequest();
        req.setSysProtocol(com.aliyuncs.http.ProtocolType.HTTPS);
        req.setSysConnectTimeout(3000);
        req.setSysReadTimeout(5000);
        req.setPhoneNumbers(phone);
        req.setSignName(sign);
        req.setTemplateCode(template);
        req.setTemplateParam("{\"code\":\"" + code + "\"}");
        try {
            SendSmsResponse response = client.getAcsResponse(req, false, 0);
            if (!"OK".equals(response.getCode())) throw OwnerSms.unavailable();
        } catch (ClientException e) { throw OwnerSms.unavailable(); }
    }
}

@Component
@Profile("local-sms")
class LocalOwnerSms implements OwnerSms {
    private final Path outbox;
    LocalOwnerSms(@Value("${OWNER_SMS_OUTBOX:${user.home}/.chargecloud/sms}") String path) { outbox = Paths.get(path); }
    public void deliver(String phone, OwnerController.Purpose purpose, String code) {
        try {
            Files.createDirectories(outbox, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            Path temp = Files.createTempFile(outbox, "code-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            try {
                Files.write(temp, code.getBytes(StandardCharsets.US_ASCII));
                Files.move(temp, outbox.resolve(phone + "-" + purpose + ".txt"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException e) { throw OwnerSms.unavailable(); }
    }
}
