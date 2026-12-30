package com.store.security;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtUtilTest {

    private JwtUtil newJwtUtil(String secret, long expireHours) {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", secret);
        ReflectionTestUtils.setField(jwtUtil, "expireHours", expireHours);
        jwtUtil.init();
        return jwtUtil;
    }

    @Test
    void createAndParseToken() {
        JwtUtil jwtUtil = newJwtUtil("01234567890123456789012345678901", 24);
        String token = jwtUtil.createToken(7, "alice", Roles.USER);
        JwtPayload payload = jwtUtil.parseToken(token);
        assertEquals(7, payload.getUid());
        assertEquals("alice", payload.getUsername());
        assertEquals(Roles.USER, payload.getRole());
        assertEquals(3, token.split("\\.").length);
    }

    @Test
    void tamperedTokenIsRejected() {
        JwtUtil jwtUtil = newJwtUtil("01234567890123456789012345678901", 24);
        String token = jwtUtil.createToken(7, "alice", Roles.USER);
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("A") ? "BB" : "AA");
        assertThrows(JwtException.class, () -> jwtUtil.parseToken(tampered));
    }

    @Test
    void expiredTokenIsRejected() {
        JwtUtil jwtUtil = newJwtUtil("01234567890123456789012345678901", 24);
        ReflectionTestUtils.setField(jwtUtil, "expireHours", -1L);
        String token = jwtUtil.createToken(7, "alice", Roles.USER);
        JwtException ex = assertThrows(JwtException.class, () -> jwtUtil.parseToken(token));
        assertEquals("登录已过期，请重新登录", ex.getMessage());
    }

    @Test
    void shortSecretFailsFast() {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "too-short");
        ReflectionTestUtils.setField(jwtUtil, "expireHours", 24L);
        assertThrows(IllegalStateException.class, jwtUtil::init);
    }

    @Test
    void tokenSignedWithDifferentSecretIsRejected() {
        JwtUtil issuer = newJwtUtil("01234567890123456789012345678901", 24);
        JwtUtil verifier = newJwtUtil("ffffffffffffffffffffffffffffffff", 24);
        String token = issuer.createToken(7, "alice", Roles.USER);
        assertThrows(JwtException.class, () -> verifier.parseToken(token));
    }
}
