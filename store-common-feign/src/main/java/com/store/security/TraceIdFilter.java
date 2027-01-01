package com.store.security;

import org.slf4j.MDC;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;

/**
 * 全链路 traceId 过滤器（Servlet 服务）：
 * - 优先读取网关透传的 X-Request-Id（也兼容 X-Trace-Id），没有则生成 16 位随机 id；
 * - 写入 SLF4J MDC 的 traceId，配合 logging.pattern.console 里的 %X{traceId:-} 输出到每行日志；
 * - 响应头回写 X-Request-Id，方便前端/压测工具/curl 按 id 串联排查。
 */
public class TraceIdFilter implements Filter {

    public static final String TRACE_ID = "traceId";
    public static final String HEADER = "X-Request-Id";

    @Override
    public void init(FilterConfig filterConfig) {
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String traceId = null;
        if (request instanceof HttpServletRequest) {
            HttpServletRequest httpRequest = (HttpServletRequest) request;
            traceId = sanitize(httpRequest.getHeader(HEADER));
            if (traceId == null) {
                traceId = sanitize(httpRequest.getHeader("X-Trace-Id"));
            }
        }
        if (traceId == null) {
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        MDC.put(TRACE_ID, traceId);
        if (request instanceof HttpServletRequest) {
            // 同时放进 request attribute：Feign 拦截器/异步处理取当前链路 id 时更可靠（不依赖日志实现）
            ((HttpServletRequest) request).setAttribute(TRACE_ID, traceId);
        }
        if (response instanceof HttpServletResponse) {
            ((HttpServletResponse) response).setHeader(HEADER, traceId);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(TRACE_ID);
        }
    }

    @Override
    public void destroy() {
    }

    private String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.trim().replaceAll("[^A-Za-z0-9_\\-]", "");
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
    }
}
