package com.paystream.gateway.ratelimit;

import reactor.core.publisher.Mono;

/**
 * Strategy interface for gateway rate limiting.
 * Decouples the gateway routing filter from the underlying persistence store (Redis/In-Memory).
 */
public interface GatewayRateLimiter {

    /**
     * Checks if an operation with the given key is allowed under the rate limit.
     *
     * @param key           unique rate limit key (e.g. ratelimit:login:ip:1.2.3.4)
     * @param maxRequests   maximum allowed requests in the window
     * @param windowSeconds length of the window in seconds
     * @return Mono emitting the rate limit evaluation result
     */
    Mono<RateLimitResult> isAllowed(String key, int maxRequests, int windowSeconds);
}
