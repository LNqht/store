package com.store.security;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;

/**
 * 服务间调用凭据透传：
 * 1) admin-service 的 Feign 调用携带 session 中的 adminToken；
 * 2) 消费者链路把浏览器请求的 Authorization 原样转发；
 * 3) 所有 Feign 调用附带内部服务令牌 X-Internal-Token（用于库存预扣/释放等内部接口）；
 * 4) 透传全链路 traceId：从当前线程 MDC 取 TraceIdFilter 写入的 traceId（没有则回退读原始请求头），
 *    以 X-Request-Id 写入下游请求头，下游 TraceIdFilter 会沿用它，保证 A→B→C 多跳调用日志同一个 traceId。
 */
public class FeignAuthRequestInterceptor implements RequestInterceptor {

    @Value("${INTERNAL_API_TOKEN:}")
    private String internalToken;

    @Override
    public void apply(RequestTemplate template) {
        if (internalToken != null && !internalToken.isEmpty()) {
            template.header("X-Internal-Token", internalToken);
        }
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
        if (!(requestAttributes instanceof ServletRequestAttributes)) {
            return;
        }
        HttpServletRequest request = ((ServletRequestAttributes) requestAttributes).getRequest();
        String authorization = null;
        HttpSession session = request.getSession(false);
        if (session != null) {
            Object adminToken = session.getAttribute("adminToken");
            if (adminToken instanceof String && !((String) adminToken).isEmpty()) {
                authorization = "Bearer " + adminToken;
            }
        }
        if (authorization == null) {
            String header = request.getHeader("Authorization");
            if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                authorization = header;
            }
        }
        if (authorization != null) {
            template.header("Authorization", authorization);
        }
        String traceId = MDC.get(TraceIdFilter.TRACE_ID);
        if ((traceId == null || traceId.isEmpty())
                && requestAttributes instanceof ServletRequestAttributes) {
            javax.servlet.http.HttpServletRequest current = ((ServletRequestAttributes) requestAttributes).getRequest();
            Object attr = current.getAttribute(TraceIdFilter.TRACE_ID);
            if (attr instanceof String) {
                traceId = (String) attr;
            }
            if (traceId == null || traceId.isEmpty()) {
                traceId = current.getHeader(TraceIdFilter.HEADER);
            }
        }
        if (traceId != null && !traceId.trim().isEmpty()) {
            template.header(TraceIdFilter.HEADER, traceId.trim());
        }
    }
}
