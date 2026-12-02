package com.paystream.gateway.filter;

import com.paystream.gateway.security.JwksCache;
import com.paystream.gateway.util.GatewayResponseUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.security.PublicKey;
import java.util.List;
import java.util.UUID;

/**
 * Gateway-wide JWT validation and correlation ID filter.
 *
 * For every request it:
 *  1. Ensures a unique X-Correlation-ID header exists across request and response.
 *  2. Strips untrusted incoming identity headers (X-User-Id, X-User-Role) to prevent identity spoofing.
 *  3. Skips permit-all paths (auth endpoints, JWKS, actuator health).
 *  4. Extracts and validates the Bearer token using the cached JWKS public key.
 *  5. Injects verified X-User-Id and X-User-Role headers for downstream services.
 *  6. Strips the Authorization header before forwarding downstream.
 *  7. Returns standardized RFC-7807 JSON error responses on failure.
 */
@Component
public class JwtGlobalFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(JwtGlobalFilter.class);

    private static final List<String> PERMIT_ALL_PREFIXES = List.of(
            "/api/v1/auth/",
            "/.well-known/",
            "/actuator/health"
    );

    private final JwksCache jwksCache;

    public JwtGlobalFilter(JwksCache jwksCache) {
        this.jwksCache = jwksCache;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        String incomingTrace = exchange.getRequest().getHeaders().getFirst("X-Correlation-ID");
        String correlationId = (incomingTrace != null && !incomingTrace.isBlank())
                ? incomingTrace
                : UUID.randomUUID().toString();
        exchange.getResponse().getHeaders().set("X-Correlation-ID", correlationId);
        ServerHttpRequest.Builder requestBuilder = exchange.getRequest().mutate()
                .header("X-Correlation-ID", correlationId)
                .headers(h -> {
                    h.remove("X-User-Id");
                    h.remove("X-User-Role");
                });
        if (isPermitAll(path)) {
            return chain.filter(exchange.mutate().request(requestBuilder.build()).build());
        }
        String authHeader = exchange.getRequest().getHeaders().getFirst("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.warn("Missing or malformed Authorization header path={} correlationId={}", path, correlationId);
            return GatewayResponseUtil.writeError(
                    exchange,
                    HttpStatus.UNAUTHORIZED,
                    "PS-4001",
                    "Missing or malformed Authorization header",
                    correlationId
            );
        }

        String token = authHeader.substring(7).trim();
        try {
            PublicKey publicKey = jwksCache.getPublicKey();
            Claims claims = Jwts.parser()
                    .verifyWith(publicKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String userId = claims.getSubject();
            String role   = claims.get("role", String.class);

            if (userId == null || userId.isBlank()) {
                log.warn("JWT token missing subject (userId) path={} correlationId={}", path, correlationId);
                return GatewayResponseUtil.writeError(
                        exchange,
                        HttpStatus.UNAUTHORIZED,
                        "PS-4001",
                        "Invalid token: missing user subject",
                        correlationId
                );
            }

            ServerHttpRequest mutatedRequest = requestBuilder
                    .header("X-User-Id", userId)
                    .header("X-User-Role", role != null ? role : "ROLE_USER")
                    .headers(h -> h.remove("Authorization")) // strip Bearer token before internal forwarding
                    .build();

            return chain.filter(exchange.mutate().request(mutatedRequest).build());

        } catch (ExpiredJwtException e) {
            log.warn("JWT expired path={} correlationId={} message={}", path, correlationId, e.getMessage());
            return GatewayResponseUtil.writeError(
                    exchange,
                    HttpStatus.UNAUTHORIZED,
                    "PS-4002",
                    "Authentication token expired",
                    correlationId
            );
        } catch (JwtException e) {
            log.warn("JWT validation failed path={} correlationId={} reason={}", path, correlationId, e.getMessage());
            return GatewayResponseUtil.writeError(
                    exchange,
                    HttpStatus.UNAUTHORIZED,
                    "PS-4001",
                    "Invalid authentication credentials",
                    correlationId
            );
        } catch (IllegalStateException e) {
            log.error("JWKS key unavailable path={} correlationId={} reason={}", path, correlationId, e.getMessage());
            return GatewayResponseUtil.writeError(
                    exchange,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "PS-5002",
                    "Authentication service is temporarily unavailable",
                    correlationId
            );
        }
    }

    @Override
    public int getOrder() {
        // Run before route predicates and rate limiter
        return -100;
    }

    private boolean isPermitAll(String path) {
        return PERMIT_ALL_PREFIXES.stream().anyMatch(path::startsWith);
    }
}
