package com.store.security;

import com.qiuhongtao.constants.UserConstants;
import com.qiuhongtao.utils.MD5Util;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 密码服务：新密码统一 BCrypt；历史 MD5(密码+固定盐) 仅在登录校验时兼容，
 * 登录成功后由业务层重新编码升级为 BCrypt。
 */
public class PasswordService {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public String encode(String rawPassword) {
        return encoder.encode(rawPassword);
    }

    public boolean isLegacyHash(String storedPassword) {
        return storedPassword != null
                && !storedPassword.startsWith("$2a$")
                && !storedPassword.startsWith("$2b$")
                && !storedPassword.startsWith("$2y$");
    }

    public boolean matches(String rawPassword, String storedPassword) {
        if (rawPassword == null || storedPassword == null) {
            return false;
        }
        if (!isLegacyHash(storedPassword)) {
            return encoder.matches(rawPassword, storedPassword);
        }
        try {
            String md5 = MD5Util.encode(rawPassword + UserConstants.USER_SLAT);
            return MessageDigest.isEqual(
                    md5.getBytes(StandardCharsets.UTF_8),
                    storedPassword.trim().toUpperCase().getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            return false;
        }
    }
}
