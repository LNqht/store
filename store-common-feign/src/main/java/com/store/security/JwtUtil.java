package com.store.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;

import javax.annotation.PostConstruct;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 轻量 HS256 JWT 工具（无额外 JWT 依赖）。
 * 密钥来自环境变量 JWT_SECRET（至少 32 字节），有效期来自 JWT_EXPIRE_HOURS（默认 24 小时）。
 */
public class JwtUtil {

    private static final String HEADER = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${JWT_SECRET:}")
    private String secret;

    @Value("${JWT_EXPIRE_HOURS:24}")
    private long expireHours;

    @PostConstruct
    public void init() {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "JWT_SECRET 未配置或长度不足 32 字节。请通过环境变量设置（例如 openssl rand -base64 48 生成）。");
        }
        if (expireHours <= 0) {
            expireHours = 24;
        }
    }

    public String createToken(Integer userId, String username, String role) {
        long now = System.currentTimeMillis() / 1000L;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("uid", userId);
        payload.put("username", username);
        payload.put("role", role);
        payload.put("iat", now);
        payload.put("exp", now + expireHours * 3600L);
        try {
            String headerB64 = base64Url(HEADER.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = base64Url(objectMapper.writeValueAsBytes(payload));
            String signingInput = headerB64 + "." + payloadB64;
            String signature = base64Url(hmac(signingInput));
            return signingInput + "." + signature;
        } catch (Exception e) {
            throw new IllegalStateException("生成 token 失败", e);
        }
    }

    public JwtPayload parseToken(String token) {
        if (token == null || token.isEmpty()) {
            throw new JwtException("token 为空");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new JwtException("token 格式错误");
        }
        try {
            String signingInput = parts[0] + "." + parts[1];
            byte[] expected = hmac(signingInput);
            byte[] actual = Base64.getUrlDecoder().decode(parts[2]);
            // 常量时间比较，避免签名时序攻击
            if (!MessageDigest.isEqual(expected, actual)) {
                throw new JwtException("token 签名无效");
            }
            JwtPayload payload = objectMapper.readValue(Base64.getUrlDecoder().decode(parts[1]), JwtPayload.class);
            long now = System.currentTimeMillis() / 1000L;
            if (payload.getExp() == null || payload.getExp() < now) {
                throw new JwtException("登录已过期，请重新登录");
            }
            if (payload.getUid() == null || payload.getRole() == null) {
                throw new JwtException("token 缺少必要字段");
            }
            return payload;
        } catch (JwtException e) {
            throw e;
        } catch (Exception e) {
            throw new JwtException("token 解析失败");
        }
    }

    private byte[] hmac(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
