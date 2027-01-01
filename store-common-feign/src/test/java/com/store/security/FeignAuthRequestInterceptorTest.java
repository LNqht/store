package com.store.security;

import feign.RequestTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeignAuthRequestInterceptorTest {

    private final FeignAuthRequestInterceptor interceptor = new FeignAuthRequestInterceptor();

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
        MDC.remove(TraceIdFilter.TRACE_ID);
    }

    private FeignAuthRequestInterceptor interceptorWithToken() {
        ReflectionTestUtils.setField(interceptor, "internalToken", "0123456789abcdef0123456789abcdef");
        return interceptor;
    }

    @Test
    void forwardsInternalTokenAndUserAuthorization() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer user.token.value");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        RequestTemplate template = new RequestTemplate();
        interceptorWithToken().apply(template);

        Map<String, Collection<String>> headers = template.headers();
        assertEquals("0123456789abcdef0123456789abcdef", headers.get("X-Internal-Token").iterator().next());
        assertEquals("Bearer user.token.value", headers.get("Authorization").iterator().next());
    }

    @Test
    void propagatesTraceIdFromCurrentRequestToDownstreamHeader() {
        // TraceIdFilter 会把 traceId 同时写入 MDC 与 request attribute，这里验证从当前请求取到并透传
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(TraceIdFilter.TRACE_ID, "trace-abc-123");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        RequestTemplate template = new RequestTemplate();
        interceptorWithToken().apply(template);
        assertTrue(template.headers().containsKey("X-Request-Id"));
        assertEquals("trace-abc-123", template.headers().get("X-Request-Id").iterator().next());
    }

    @Test
    void traceIdFallsBackToIncomingRequestHeaderWhenMdcMissing() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "hdr-trace-999");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        RequestTemplate template = new RequestTemplate();
        interceptorWithToken().apply(template);
        assertEquals("hdr-trace-999", template.headers().get("X-Request-Id").iterator().next());
    }

    @Test
    void prefersAdminTokenStoredInSession() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer consumer.token.value");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("adminToken", "admin.token.value");
        request.setSession(session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        RequestTemplate template = new RequestTemplate();
        interceptorWithToken().apply(template);

        assertEquals("Bearer admin.token.value", template.headers().get("Authorization").iterator().next());
    }
}
