package com.paystream.common.api;

import com.paystream.common.constant.ErrorCode;

import java.time.Instant;

/**
 * Unified response envelope for every REST endpoint across all PayStream services.
 * Controllers MUST return {@code ResponseEntity<ApiResponse<T>>}; returning raw
 * domain objects or {@code Map<String,Object>} is a violation of the API contract.
 *
 * <p>Conforms to RFC 7807 problem details principles for error payloads,
 * guaranteeing predictable, machine-readable error codes, human-friendly messages,
 * and distributed tracing identifiers without leaking internal implementation details.
 */
public record ApiResponse<T>(
        boolean success,
        T data,
        String errorCode,
        String errorMessage,
        String timestamp,
        String traceId
) {

    /** Successful response — data payload present, no error fields. */
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(true, data, null, null, Instant.now().toString(), null);
    }

    /** Successful response with explicit trace/correlation ID. */
    public static <T> ApiResponse<T> success(T data, String traceId) {
        return new ApiResponse<>(true, data, null, null, Instant.now().toString(), traceId);
    }

    /** Error response derived from a typed {@link ErrorCode} using its default message. */
    public static <T> ApiResponse<T> error(ErrorCode code) {
        return new ApiResponse<>(false, null, code.getCode(), code.getDefaultMessage(), Instant.now().toString(), null);
    }

    /** Error response derived from a typed {@link ErrorCode} and explicit message. */
    public static <T> ApiResponse<T> error(ErrorCode code, String message) {
        return new ApiResponse<>(false, null, code.getCode(), message, Instant.now().toString(), null);
    }

    /** Error response with correlation/trace ID for full traceability. */
    public static <T> ApiResponse<T> error(ErrorCode code, String message, String traceId) {
        return new ApiResponse<>(false, null, code.getCode(), message, Instant.now().toString(), traceId);
    }

    /** Error response derived from a typed {@link ErrorCode} with its default message and trace ID. */
    public static <T> ApiResponse<T> errorWithTrace(ErrorCode code, String traceId) {
        return new ApiResponse<>(false, null, code.getCode(), code.getDefaultMessage(), Instant.now().toString(), traceId);
    }

    /** Generic error with a raw code string — prefer the typed overload where possible. */
    public static <T> ApiResponse<T> error(String rawCode, String message, String traceId) {
        return new ApiResponse<>(false, null, rawCode, message, Instant.now().toString(), traceId);
    }
}
