package com.store.security;

/**
 * JWT 校验失败（签名错误、过期、格式非法等）。
 */
public class JwtException extends RuntimeException {

    public JwtException(String message) {
        super(message);
    }
}
