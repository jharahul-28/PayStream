package com.paystream.gateway.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import jakarta.annotation.PostConstruct;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Fetches and caches the RSA public key from auth-service JWKS endpoint.
 *
 * <p>Resilience & Production Guarantees:
 * <ul>
 *   <li>In-memory atomic key caching — never calls auth-service per-request.</li>
 *   <li>Hourly background refresh schedule.</li>
 *   <li>Startup fast-retry schedule (every 10s) until auth-service comes online.</li>
 *   <li>On-demand refresh if key is not yet loaded upon incoming request (with 3s cooldown).</li>
 *   <li>Safe for unit testing via setter.</li>
 * </ul>
 */
@Component
@EnableScheduling
public class JwksCache {

    private static final Logger log = LoggerFactory.getLogger(JwksCache.class);

    private final WebClient webClient;
    private final String jwksUri;
    private final AtomicReference<PublicKey> cachedKey = new AtomicReference<>();
    private final AtomicLong lastFetchAttempt = new AtomicLong(0);

    public JwksCache(WebClient.Builder webClientBuilder,
                     @Value("${paystream.gateway.jwks-uri}") String jwksUri) {
        this.webClient = webClientBuilder.build();
        this.jwksUri   = jwksUri;
    }

    @PostConstruct
    public void init() {
        refreshKey();
    }

    @Scheduled(fixedDelay = 3_600_000) // hourly periodic refresh
    public void scheduledRefresh() {
        refreshKey();
    }

    @Scheduled(fixedDelay = 10_000) // boot retry: checks every 10s until key is successfully loaded
    public void retryOnStartup() {
        if (cachedKey.get() == null) {
            refreshKey();
        }
    }

    public synchronized void refreshKey() {
        long now = System.currentTimeMillis();
        // Cooldown of 3 seconds between fetches to prevent hammering auth-service
        if (now - lastFetchAttempt.get() < 3000) {
            return;
        }
        lastFetchAttempt.set(now);

        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> jwks = webClient.get()
                    .uri(jwksUri)
                    .retrieve()
                    .bodyToMono(Map.class)
                    .timeout(Duration.ofSeconds(3))
                    .block();

            if (jwks == null) {
                log.warn("JWKS response was null from uri={}", jwksUri);
                return;
            }

            @SuppressWarnings("unchecked")
            List<Map<String, String>> keys = (List<Map<String, String>>) jwks.get("keys");
            if (keys == null || keys.isEmpty()) {
                log.warn("No keys in JWKS response from uri={}", jwksUri);
                return;
            }

            Map<String, String> key = keys.get(0);
            PublicKey publicKey = buildRsaPublicKey(key.get("n"), key.get("e"));
            cachedKey.set(publicKey);
            log.info("JWKS public key refreshed from uri={}", jwksUri);

        } catch (Exception e) {
            log.warn("Failed to refresh JWKS key from uri={} (auth-service may still be starting): {}", jwksUri, e.getMessage());
        }
    }

    public PublicKey getPublicKey() {
        PublicKey key = cachedKey.get();
        if (key != null) {
            return key;
        }

        // Cache is empty (e.g., auth-service was not ready at startup) — attempt one cooldown-guarded refresh
        refreshKey();
        PublicKey refreshed = cachedKey.get();
        if (refreshed == null) {
            throw new IllegalStateException("JWKS public key not yet loaded");
        }
        return refreshed;
    }

    public void setPublicKeyForTest(PublicKey key) {
        this.cachedKey.set(key);
    }

    private PublicKey buildRsaPublicKey(String n, String e) throws Exception {
        byte[] modulusBytes  = Base64.getUrlDecoder().decode(n);
        byte[] exponentBytes = Base64.getUrlDecoder().decode(e);
        BigInteger modulus  = new BigInteger(1, modulusBytes);
        BigInteger exponent = new BigInteger(1, exponentBytes);
        RSAPublicKeySpec spec = new RSAPublicKeySpec(modulus, exponent);
        return KeyFactory.getInstance("RSA").generatePublic(spec);
    }
}
