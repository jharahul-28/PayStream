package com.paystream.gateway.ratelimit;

/**
 * Result of evaluating a rate limit policy.
 *
 * @param allowed       whether the request is allowed through
 * @param currentCount  the number of requests observed in the current window
 * @param remaining     the number of requests remaining before the limit is breached
 * @param resetSeconds  seconds until the current window resets
 */
public record RateLimitResult(
        boolean allowed,
        long currentCount,
        long remaining,
        long resetSeconds
) {
    public static RateLimitResult allowed(long currentCount, long remaining, long resetSeconds) {
        return new RateLimitResult(true, currentCount, remaining, resetSeconds);
    }

    public static RateLimitResult rejected(long currentCount, long resetSeconds) {
        return new RateLimitResult(false, currentCount, 0, resetSeconds);
    }
}
