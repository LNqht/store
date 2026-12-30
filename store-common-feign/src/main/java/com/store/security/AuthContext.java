package com.store.security;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;

/**
 * 从当前请求读取 AuthInterceptor 校验通过后的身份信息。
 * 业务代码不要信任请求体里的 user_id，统一用这里拿到的 userId。
 */
public final class AuthContext {

    public static final String ATTR_USER_ID = "auth.userId";
    public static final String ATTR_USERNAME = "auth.username";
    public static final String ATTR_ROLE = "auth.role";

    private AuthContext() {
    }

    public static Integer userId() {
        Object value = attr(ATTR_USER_ID);
        return value instanceof Integer ? (Integer) value : null;
    }

    public static String username() {
        Object value = attr(ATTR_USERNAME);
        return value instanceof String ? (String) value : null;
    }

    public static String role() {
        Object value = attr(ATTR_ROLE);
        return value instanceof String ? (String) value : null;
    }

    private static Object attr(String name) {
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
        if (requestAttributes instanceof ServletRequestAttributes) {
            HttpServletRequest request = ((ServletRequestAttributes) requestAttributes).getRequest();
            return request.getAttribute(name);
        }
        return null;
    }
}
