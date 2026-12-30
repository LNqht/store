package com.store.security;

/**
 * 角色常量。消费者与管理员使用不同角色的 JWT，互不通用。
 */
public final class Roles {

    public static final String USER = "USER";
    public static final String ADMIN = "ADMIN";

    private Roles() {
    }
}
