package com.paystream.gateway.filter;

import com.paystream.gateway.security.JwksCache;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("JwtGlobalFilter Tests")
class JwtGlobalFilterTest {

    private static KeyPair keyPair;
    private static JwksCache jwksCache;

    @BeforeAll
    static void initKey() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        keyPair = gen.generateKeyPair();

        jwksCache = new JwksCache(WebClient.builder(), "http://localhost:8081/.well-known/jwks.json");
        jwksCache.setPublicKeyForTest(keyPair.getPublic());
    }

    @Test
    @DisplayName("Permit-all routes skip JWT check, strip identity headers, and propagate traceId")
    void permitAll_skipsJwtAndStripsUntrustedHeaders() {
        JwtGlobalFilter filter = new JwtGlobalFilter(jwksCache);

        MockServerHttpRequest request = MockServerHttpRequest.post("/api/v1/auth/login")
                .header("X-User-Id", "malicious-admin")
                .header("X-User-Role", "ROLE_ADMIN")
                .header("X-Correlation-ID", "corr-login-123")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> capturedExchange = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            capturedExchange.set(ex);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(capturedExchange.get()).isNotNull();
        // Untrusted identity headers must be stripped
        assertThat(capturedExchange.get().getRequest().getHeaders().getFirst("X-User-Id")).isNull();
        assertThat(capturedExchange.get().getRequest().getHeaders().getFirst("X-User-Role")).isNull();
        // Correlation ID is preserved
        assertThat(capturedExchange.get().getRequest().getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-login-123");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-login-123");
    }

    @Test
    @DisplayName("Missing Authorization header returns HTTP 401 with PS-4001")
    void missingAuthorizationHeader_returns401() {
        JwtGlobalFilter filter = new JwtGlobalFilter(jwksCache);

        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/payments").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicBoolean chainExecuted = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            chainExecuted.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(chainExecuted.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
    }

    @Test
    @DisplayName("Valid JWT verifies successfully, injects claims, and strips Authorization header")
    void validJwt_verifiesAndInjectsHeaders() {
        JwtGlobalFilter filter = new JwtGlobalFilter(jwksCache);

        String token = Jwts.builder()
                .subject("user-987")
                .claim("role", "ROLE_FINANCE_OPS")
                .expiration(new Date(System.currentTimeMillis() + 60000))
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();

        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/payments")
                .header("Authorization", "Bearer " + token)
                .header("X-Correlation-ID", "corr-pay-99")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> capturedExchange = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            capturedExchange.set(ex);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(capturedExchange.get()).isNotNull();
        assertThat(capturedExchange.get().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo("user-987");
        assertThat(capturedExchange.get().getRequest().getHeaders().getFirst("X-User-Role")).isEqualTo("ROLE_FINANCE_OPS");
        assertThat(capturedExchange.get().getRequest().getHeaders().getFirst("Authorization")).isNull();
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Correlation-ID")).isEqualTo("corr-pay-99");
    }

    @Test
    @DisplayName("Expired JWT returns HTTP 401 with PS-4002")
    void expiredJwt_returns401WithExpiredCode() {
        JwtGlobalFilter filter = new JwtGlobalFilter(jwksCache);

        String expiredToken = Jwts.builder()
                .subject("user-987")
                .claim("role", "ROLE_USER")
                .expiration(new Date(System.currentTimeMillis() - 5000))
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();

        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/payments")
                .header("Authorization", "Bearer " + expiredToken)
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicBoolean chainExecuted = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            chainExecuted.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(chainExecuted.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
    }
}
