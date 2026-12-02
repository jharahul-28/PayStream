package com.paystream.gateway.filter;

import com.paystream.gateway.ratelimit.GatewayRateLimiter;
import com.paystream.gateway.util.GatewayResponseUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Unified Gateway rate limiting filter.
 *
 * <p>Enforces route-specific and user/IP-level rate limit policies:
 * <ul>
 *   <li>POST /api/v1/auth/login    — 5 req/min per IP (anti-brute-force)</li>
 *   <li>POST /api/v1/auth/register — 3 req/min per IP (anti-account-stuffing)</li>
 *   <li>POST /api/v1/payments      — 50 req/min per authenticated user (or IP)</li>
 *   <li>/api/v1/fraud/check        — 200 req/min service-wide</li>
 *   <li>All other endpoints        — 100 req/min per authenticated user (or IP)</li>
 * </ul>
 *
 * <p>Emits standard rate limiting headers on all responses:
 * <ul>
 *   <li>X-RateLimit-Limit</li>
 *   <li>X-RateLimit-Remaining</li>
 *   <li>X-RateLimit-Reset</li>
 *   <li>Retry-After (on HTTP 429)</li>
 * </ul>
 */
@Component
public class RateLimitFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private static final String KEY_PREFIX = "ratelimit:";
    private static final int WINDOW_SECONDS = 60;

    private final GatewayRateLimiter rateLimiter;

    public RateLimitFilter(GatewayRateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        HttpMethod method = exchange.getRequest().getMethod();
        String userId = exchange.getRequest().getHeaders().getFirst("X-User-Id");
        String correlationId = exchange.getRequest().getHeaders().getFirst("X-Correlation-ID");
        String clientIp = getClientIp(exchange);

        RoutePolicy policy = resolvePolicy(path, method, userId, clientIp);

        return rateLimiter.isAllowed(policy.key(), policy.maxRequests(), WINDOW_SECONDS)
                .flatMap(result -> {
                    ServerHttpResponse response = exchange.getResponse();
                    HttpHeaders headers = response.getHeaders();
                    headers.set("X-RateLimit-Limit", String.valueOf(policy.maxRequests()));
                    headers.set("X-RateLimit-Remaining", String.valueOf(result.remaining()));
                    headers.set("X-RateLimit-Reset", String.valueOf(result.resetSeconds()));

                    if (!result.allowed()) {
                        log.warn("Rate limit exceeded key={} count={} limit={} correlationId={}",
                                policy.key(), result.currentCount(), policy.maxRequests(), correlationId);
                        headers.set("Retry-After", String.valueOf(result.resetSeconds()));
                        String errorMsg = String.format("Rate limit exceeded. Please retry after %d seconds.", result.resetSeconds());
                        return GatewayResponseUtil.writeError(
                                exchange,
                                HttpStatus.TOO_MANY_REQUESTS,
                                "PS-4029",
                                errorMsg,
                                correlationId
                        );
                    }
                    return chain.filter(exchange);
                });
    }

    public RoutePolicy resolvePolicy(String path, HttpMethod method, String userId, String clientIp) {
        if (HttpMethod.POST.equals(method) && "/api/v1/auth/login".equals(path)) {
            return new RoutePolicy(KEY_PREFIX + "login:ip:" + clientIp, 5);
        }
        if (HttpMethod.POST.equals(method) && "/api/v1/auth/register".equals(path)) {
            return new RoutePolicy(KEY_PREFIX + "register:ip:" + clientIp, 3);
        }
        if (HttpMethod.POST.equals(method) && "/api/v1/payments".equals(path)) {
            String idKey = (userId != null && !userId.isBlank()) ? "user:" + userId : "ip:" + clientIp;
            return new RoutePolicy(KEY_PREFIX + "payments:" + idKey, 50);
        }
        if (path != null && path.startsWith("/api/v1/fraud/check")) {
            return new RoutePolicy(KEY_PREFIX + "fraud-check:global", 200);
        }
        String idKey = (userId != null && !userId.isBlank()) ? "user:" + userId : "ip:" + clientIp;
        return new RoutePolicy(KEY_PREFIX + "global:" + idKey, 100);
    }

    @Override
    public int getOrder() {
        // Run after JWT filter (which sets X-User-Id and X-Correlation-ID) but before routing
        return -50;
    }

    private String getClientIp(ServerWebExchange exchange) {
        String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        var remoteAddress = exchange.getRequest().getRemoteAddress();
        return remoteAddress != null && remoteAddress.getAddress() != null
                ? remoteAddress.getAddress().getHostAddress()
                : "unknown";
    }

    public record RoutePolicy(String key, int maxRequests) {}
}
