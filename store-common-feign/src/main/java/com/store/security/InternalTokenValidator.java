package com.store.security;

import org.springframework.beans.factory.annotation.Value;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 校验服务间内部令牌（环境变量 INTERNAL_API_TOKEN，必须至少 16 字节）。
 * 未配置时一律拒绝，避免内部接口裸奔。
 */
public class InternalTokenValidator {

    @Value("${INTERNAL_API_TOKEN:}")
    private String expectedToken;

    public boolean isValid(String providedToken) {
        if (expectedToken == null || expectedToken.getBytes(StandardCharsets.UTF_8).length < 16 || providedToken == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expectedToken.getBytes(StandardCharsets.UTF_8),
                providedToken.getBytes(StandardCharsets.UTF_8));
    }
}
