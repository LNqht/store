package com.store.security;

import lombok.Data;

/**
 * JWT 载荷。uid 为消费者 userId 或管理员 userId。
 */
@Data
public class JwtPayload {

    private Integer uid;
    private String username;
    private String role;
    private Long iat;
    private Long exp;
}
