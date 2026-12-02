package com.paystream.gateway.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Utility for writing standardized JSON error envelopes in Spring Cloud Gateway.
 * Aligns with the RFC 7807 problem details pattern and PayStream ApiResponse envelope.
 */
public final class GatewayResponseUtil {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private GatewayResponseUtil() {}

    public static Mono<Void> writeError(
            ServerWebExchange exchange,
            HttpStatus status,
            String errorCode,
            String errorMessage,
            String traceId) {

        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        if (traceId != null && !traceId.isBlank()) {
            response.getHeaders().set("X-Correlation-ID", traceId);
        }

        GatewayErrorResponse errorBody = GatewayErrorResponse.of(errorCode, errorMessage, traceId);
        byte[] bytes;
        try {
            bytes = OBJECT_MAPPER.writeValueAsBytes(errorBody);
        } catch (JsonProcessingException e) {
            String fallback = String.format(
                    "{\"success\":false,\"data\":null,\"errorCode\":\"%s\",\"errorMessage\":\"%s\",\"timestamp\":\"%s\",\"traceId\":\"%s\"}",
                    errorCode, errorMessage, Instant.now(), traceId != null ? traceId : "");
            bytes = fallback.getBytes(StandardCharsets.UTF_8);
        }

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    public record GatewayErrorResponse(
            boolean success,
            Object data,
            String errorCode,
            String errorMessage,
            String timestamp,
            String traceId
    ) {
        public static GatewayErrorResponse of(String errorCode, String errorMessage, String traceId) {
            return new GatewayErrorResponse(false, null, errorCode, errorMessage, Instant.now().toString(), traceId);
        }
    }
}
