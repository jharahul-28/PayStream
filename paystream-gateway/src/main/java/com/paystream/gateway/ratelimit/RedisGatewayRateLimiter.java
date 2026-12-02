package com.paystream.gateway.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Production-grade Redis rate limiter implementing an atomic Lua script.
 *
 * <p>Key engineering guarantees:
 * <ul>
 *   <li>Atomic increment and TTL initialization in a single Redis round trip.</li>
 *   <li>Zero chance of orphaned keys without expiration (solves the classic INCR + EXPIRE race condition).</li>
 *   <li>Fail-open resilience: If Redis is down, times out, or disconnects, errors are caught,
 *       logged with WARN, and requests are allowed through to avoid taking down critical payment flows.</li>
 * </ul>
 */
@Component
public class RedisGatewayRateLimiter implements GatewayRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisGatewayRateLimiter.class);

    private static final String LUA_SCRIPT =
            "local current = redis.call('INCR', KEYS[1])\n" +
            "if current == 1 then\n" +
            "    redis.call('EXPIRE', KEYS[1], ARGV[1])\n" +
            "end\n" +
            "local ttl = redis.call('TTL', KEYS[1])\n" +
            "return {current, ttl}";

    private final ReactiveStringRedisTemplate redisTemplate;
    private final RedisScript<List> script;

    public RedisGatewayRateLimiter(ReactiveStringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.script = RedisScript.of(LUA_SCRIPT, List.class);
    }

    @Override
    public Mono<RateLimitResult> isAllowed(String key, int maxRequests, int windowSeconds) {
        return redisTemplate.execute(script, List.of(key), List.of(String.valueOf(windowSeconds)))
                .next()
                .map(result -> {
                    List<?> list = (List<?>) result;
                    long current = ((Number) list.get(0)).longValue();
                    long ttl = ((Number) list.get(1)).longValue();
                    long resetSeconds = ttl > 0 ? ttl : windowSeconds;

                    if (current > maxRequests) {
                        return RateLimitResult.rejected(current, resetSeconds);
                    }
                    long remaining = Math.max(0, maxRequests - current);
                    return RateLimitResult.allowed(current, remaining, resetSeconds);
                })
                .onErrorResume(ex -> {
                    // Fail-open strategy: log warning and permit request if Redis is down
                    log.warn("Rate limiter failed open due to Redis error key={} error={}", key, ex.getMessage());
                    return Mono.just(RateLimitResult.allowed(1, maxRequests - 1, windowSeconds));
                });
    }
}
