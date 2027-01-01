package com.qiuhongtao.gateway.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * 网关全链路 traceId：
 * - 入口读取 X-Request-Id（前端/curl/压测可传入），没有则生成 16 位 id；
 * - 透传给下游微服务（下游 TraceIdFilter 会写入 MDC 日志）；
 * - 响应头回写 X-Request-Id，客户端可据此在日志中串联整条链路；
 * - 网关自身打印入口/耗时日志。
 */
@Component
public class TraceIdGlobalFilter implements GlobalFilter, Ordered {

    public static final String TRACE_HEADER = "X-Request-Id";
    private static final Logger log = LoggerFactory.getLogger(TraceIdGlobalFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String traceId = sanitize(exchange.getRequest().getHeaders().getFirst(TRACE_HEADER));
        if (traceId == null) {
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        final String finalTraceId = traceId;
        ServerHttpRequest mutatedRequest = exchange.getRequest().mutate()
                .header(TRACE_HEADER, finalTraceId)
                .build();
        ServerWebExchange mutatedExchange = exchange.mutate().request(mutatedRequest).build();
        mutatedExchange.getResponse().getHeaders().set(TRACE_HEADER, finalTraceId);
        final long start = System.currentTimeMillis();
        log.info("[gateway] traceId={} {} {}", finalTraceId,
                exchange.getRequest().getMethod(), exchange.getRequest().getURI().getPath());
        return chain.filter(mutatedExchange).doFinally(signal ->
                log.info("[gateway] traceId={} done in {} ms", finalTraceId, System.currentTimeMillis() - start));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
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
