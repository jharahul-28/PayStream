package com.paystream.gateway.filter;

import com.paystream.gateway.ratelimit.GatewayRateLimiter;
import com.paystream.gateway.ratelimit.RateLimitResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("RateLimitFilter Tests")
class RateLimitFilterTest {

    @Test
    @DisplayName("resolvePolicy maps POST /api/v1/auth/login to 5 req/min per IP")
    void resolvePolicy_loginRoute() {
        RateLimitFilter filter = new RateLimitFilter((key, max, win) -> Mono.empty());
        RateLimitFilter.RoutePolicy policy = filter.resolvePolicy("/api/v1/auth/login", HttpMethod.POST, null, "192.168.1.1");

        assertThat(policy.key()).isEqualTo("ratelimit:login:ip:192.168.1.1");
        assertThat(policy.maxRequests()).isEqualTo(5);
    }

    @Test
    @DisplayName("resolvePolicy maps POST /api/v1/auth/register to 3 req/min per IP")
    void resolvePolicy_registerRoute() {
        RateLimitFilter filter = new RateLimitFilter((key, max, win) -> Mono.empty());
        RateLimitFilter.RoutePolicy policy = filter.resolvePolicy("/api/v1/auth/register", HttpMethod.POST, null, "192.168.1.2");

        assertThat(policy.key()).isEqualTo("ratelimit:register:ip:192.168.1.2");
        assertThat(policy.maxRequests()).isEqualTo(3);
    }

    @Test
    @DisplayName("resolvePolicy maps POST /api/v1/payments with userId to 50 req/min")
    void resolvePolicy_paymentsWithUser() {
        RateLimitFilter filter = new RateLimitFilter((key, max, win) -> Mono.empty());
        RateLimitFilter.RoutePolicy policy = filter.resolvePolicy("/api/v1/payments", HttpMethod.POST, "usr_100", "192.168.1.3");

        assertThat(policy.key()).isEqualTo("ratelimit:payments:user:usr_100");
        assertThat(policy.maxRequests()).isEqualTo(50);
    }

    @Test
    @DisplayName("resolvePolicy maps POST /api/v1/payments without userId to 50 req/min by IP")
    void resolvePolicy_paymentsWithoutUser() {
        RateLimitFilter filter = new RateLimitFilter((key, max, win) -> Mono.empty());
        RateLimitFilter.RoutePolicy policy = filter.resolvePolicy("/api/v1/payments", HttpMethod.POST, null, "192.168.1.3");

        assertThat(policy.key()).isEqualTo("ratelimit:payments:ip:192.168.1.3");
        assertThat(policy.maxRequests()).isEqualTo(50);
    }

    @Test
    @DisplayName("resolvePolicy maps fraud check to 200 req/min globally")
    void resolvePolicy_fraudCheck() {
        RateLimitFilter filter = new RateLimitFilter((key, max, win) -> Mono.empty());
        RateLimitFilter.RoutePolicy policy = filter.resolvePolicy("/api/v1/fraud/check", HttpMethod.POST, "usr_999", "192.168.1.4");

        assertThat(policy.key()).isEqualTo("ratelimit:fraud-check:global");
        assertThat(policy.maxRequests()).isEqualTo(200);
    }

    @Test
    @DisplayName("resolvePolicy defaults other routes to 100 req/min per user")
    void resolvePolicy_defaultRoute() {
        RateLimitFilter filter = new RateLimitFilter((key, max, win) -> Mono.empty());
        RateLimitFilter.RoutePolicy policy = filter.resolvePolicy("/api/v1/wallets/me", HttpMethod.GET, "usr_100", "192.168.1.5");

        assertThat(policy.key()).isEqualTo("ratelimit:global:user:usr_100");
        assertThat(policy.maxRequests()).isEqualTo(100);
    }

    @Test
    @DisplayName("Allowed request sets RFC rate limit headers and executes chain")
    void allowedRequest_setsHeadersAndExecutesChain() {
        GatewayRateLimiter limiter = (key, max, win) -> Mono.just(RateLimitResult.allowed(1, 99, 58));
        RateLimitFilter filter = new RateLimitFilter(limiter);

        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/wallets")
                .header("X-User-Id", "usr_123")
                .header("X-Correlation-ID", "corr-test-1")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicBoolean chainExecuted = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            chainExecuted.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(chainExecuted.get()).isTrue();
        assertThat(exchange.getResponse().getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("100");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("99");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-RateLimit-Reset")).isEqualTo("58");
    }

    @Test
    @DisplayName("Rejected request returns HTTP 429 with Retry-After and does not execute chain")
    void rejectedRequest_returns429AndStandardEnvelope() {
        GatewayRateLimiter limiter = (key, max, win) -> Mono.just(RateLimitResult.rejected(6, 45));
        RateLimitFilter filter = new RateLimitFilter(limiter);

        MockServerHttpRequest request = MockServerHttpRequest.post("/api/v1/auth/login")
                .remoteAddress(new java.net.InetSocketAddress("10.0.0.1", 12345))
                .header("X-Correlation-ID", "corr-test-2")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicBoolean chainExecuted = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            chainExecuted.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(chainExecuted.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("45");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("5");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-RateLimit-Reset")).isEqualTo("45");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-test-2");
    }
}
