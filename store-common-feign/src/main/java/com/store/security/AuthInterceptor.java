package com.store.security;

import org.springframework.http.MediaType;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * 统一鉴权拦截器。
 * - PUBLIC：无需 token（消费者公开接口、内部 token 接口）
 * - ADMIN_ONLY：必须携带 ADMIN 角色 JWT
 * - USER_ONLY：必须携带 USER 角色 JWT
 * - 其余路径：必须登录（任意角色）
 */
public class AuthInterceptor implements HandlerInterceptor {

    private final JwtUtil jwtUtil;
    private final AntPathMatcher matcher = new AntPathMatcher();

    private static final List<String> PUBLIC = Arrays.asList(
            "/user/login", "/user/register", "/user/check", "/user/getcode", "/user/checkcode",
            "/product/list", "/product/ids", "/product/promo", "/product/hots",
            "/product/category/list", "/product/bycategory", "/product/all", "/product/detail",
            "/product/pictures", "/product/search", "/product/category/count",
            "/product/review/list",
            "/product/reserve", "/product/release",
            "/carousel/list",
            "/category", "/category/names", "/category/*",
            "/search/product",
            "/order/alipay/notify",
            "/actuator/health", "/actuator/info",
            "/error"
    );

    private static final List<String> ADMIN_ONLY = Arrays.asList(
            "/user/list", "/user/listpage", "/user/remove", "/user/update",
            "/product/save", "/product/update", "/product/remove",
            "/carousel/listpage", "/carousel/save", "/carousel/update", "/carousel/remove",
            "/category/admin/*",
            "/search/save", "/search/remove",
            "/collect/remove/bypid",
            "/cart/check",
            "/order/check", "/order/admin/*"
    );

    private static final List<String> USER_ONLY = Arrays.asList(
            "/user/address/*",
            "/cart/save", "/cart/list", "/cart/update", "/cart/remove",
            "/collect/save", "/collect/list", "/collect/remove",
            "/order/save", "/order/list", "/order/pay", "/order/cancel",
            "/order/refund/apply", "/order/refund/list", "/order/review/eligible", "/order/sync",
            "/product/review/add"
    );

    public AuthInterceptor(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (matches(PUBLIC, path)) {
            return true;
        }
        String token = extractBearerToken(request);
        if (token == null) {
            reject(response, 401, "未登录：请在请求头携带 Authorization: Bearer <token>");
            return false;
        }
        JwtPayload payload;
        try {
            payload = jwtUtil.parseToken(token);
        } catch (JwtException e) {
            reject(response, 401, e.getMessage());
            return false;
        }
        if (matches(ADMIN_ONLY, path) && !Roles.ADMIN.equals(payload.getRole())) {
            reject(response, 403, "无权访问：需要管理员权限");
            return false;
        }
        if (matches(USER_ONLY, path) && !Roles.USER.equals(payload.getRole())) {
            reject(response, 403, "该接口仅限普通用户访问");
            return false;
        }
        request.setAttribute(AuthContext.ATTR_USER_ID, payload.getUid());
        request.setAttribute(AuthContext.ATTR_USERNAME, payload.getUsername());
        request.setAttribute(AuthContext.ATTR_ROLE, payload.getRole());
        return true;
    }

    private String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = header.substring(7).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }

    private boolean matches(List<String> patterns, String path) {
        for (String pattern : patterns) {
            if (matcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"code\":\"" + status + "\",\"msg\":\"" + message + "\"}");
    }
}
