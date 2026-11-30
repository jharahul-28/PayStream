package com.paystream.common.exception;

import com.paystream.common.api.ApiResponse;
import com.paystream.common.constant.ErrorCode;
import com.paystream.common.filter.CorrelationIdFilter;
import com.paystream.common.util.IdGenerator;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.stream.Collectors;

/**
 * Centralised exception-to-HTTP mapping for all PayStream services.
 *
 * <p>Production Engineering Contract:
 * <ul>
 *   <li>Stack traces and internal details (SQL queries, class names) are NEVER exposed to clients.</li>
 *   <li>Every error response strictly follows the {@link ApiResponse} envelope.</li>
 *   <li>HTTP status codes align with RFC 7807 and REST semantics.</li>
 *   <li>Every error response includes an immutable correlation/trace ID for end-to-end observability.</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // -------------------------------------------------------------------------
    // Request Validation Errors (HTTP 400)
    // -------------------------------------------------------------------------

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpServletRequest request) {

        String traceId = resolveCorrelationId(request);
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining("; "));

        log.warn("Validation failed correlationId={} path={} errors={}",
                traceId, getRequestPath(request), detail);

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, detail, traceId));
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(
            ValidationException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Validation error correlationId={} path={} message={}",
                traceId, getRequestPath(request), ex.getMessage());

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Malformed JSON request body correlationId={} path={} error={}",
                traceId, getRequestPath(request), ex.getMessage());

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, "Malformed or unreadable JSON request body", traceId));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        String requiredType = ex.getRequiredType() != null ? ex.getRequiredType().getSimpleName() : "valid type";
        String message = String.format("Parameter '%s' must be of type '%s'", ex.getName(), requiredType);

        log.warn("Parameter type mismatch correlationId={} path={} message={}",
                traceId, getRequestPath(request), message);

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, message, traceId));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParameter(
            MissingServletRequestParameterException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        String message = String.format("Required parameter '%s' is missing", ex.getParameterName());

        log.warn("Missing parameter correlationId={} path={} message={}",
                traceId, getRequestPath(request), message);

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, message, traceId));
    }

    // -------------------------------------------------------------------------
    // HTTP Protocol Errors (405, 415)
    // -------------------------------------------------------------------------

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        String message = String.format("HTTP method '%s' is not supported for this endpoint", ex.getMethod());

        log.warn("HTTP method not supported correlationId={} path={} method={}",
                traceId, getRequestPath(request), ex.getMethod());

        return ResponseEntity
                .status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, message, traceId));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        String message = String.format("Content type '%s' is not supported", ex.getContentType());

        log.warn("Media type not supported correlationId={} path={} contentType={}",
                traceId, getRequestPath(request), ex.getContentType());

        return ResponseEntity
                .status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, message, traceId));
    }

    // -------------------------------------------------------------------------
    // Authentication & Authorisation Errors (401, 403)
    // -------------------------------------------------------------------------

    @ExceptionHandler(AuthException.class)
    public ResponseEntity<ApiResponse<Void>> handleAuth(
            AuthException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Auth failure correlationId={} path={} code={} message={}",
                traceId, getRequestPath(request), ex.getErrorCode(), ex.getMessage());

        HttpStatus status = switch (ex.getErrorCode()) {
            case AUTH_EXPIRED, AUTH_INVALID -> HttpStatus.UNAUTHORIZED;
            case AUTH_INSUFFICIENT_ROLE -> HttpStatus.FORBIDDEN;
            default -> HttpStatus.UNAUTHORIZED;
        };

        return ResponseEntity
                .status(status)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    // -------------------------------------------------------------------------
    // Resource Errors (404, 409)
    // -------------------------------------------------------------------------

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(
            ResourceNotFoundException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Resource not found correlationId={} path={} message={}",
                traceId, getRequestPath(request), ex.getMessage());

        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicate(
            DuplicateResourceException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Duplicate resource correlationId={} path={} message={}",
                traceId, getRequestPath(request), ex.getMessage());

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    // -------------------------------------------------------------------------
    // Financial Domain Errors (402, 422)
    // -------------------------------------------------------------------------

    @ExceptionHandler(InsufficientFundsException.class)
    public ResponseEntity<ApiResponse<Void>> handleInsufficientFunds(
            InsufficientFundsException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Insufficient funds correlationId={} path={} balance={} requested={}",
                traceId, getRequestPath(request), ex.getCurrentBalance(), ex.getRequestedAmount());

        return ResponseEntity
                .status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    @ExceptionHandler(FraudBlockedException.class)
    public ResponseEntity<ApiResponse<Void>> handleFraudBlocked(
            FraudBlockedException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Fraud block correlationId={} path={} message={}",
                traceId, getRequestPath(request), ex.getMessage());

        return ResponseEntity
                .status(HttpStatus.PAYMENT_REQUIRED)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    @ExceptionHandler(DomainException.class)
    public ResponseEntity<ApiResponse<Void>> handleDomain(
            DomainException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.warn("Domain business violation correlationId={} path={} code={} message={}",
                traceId, getRequestPath(request), ex.getErrorCode(), ex.getMessage());

        return ResponseEntity
                .status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    // -------------------------------------------------------------------------
    // External Service Failures (HTTP 503)
    // -------------------------------------------------------------------------

    @ExceptionHandler(ExternalServiceException.class)
    public ResponseEntity<ApiResponse<Void>> handleExternal(
            ExternalServiceException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.error("External service failure correlationId={} path={} message={}",
                traceId, getRequestPath(request), ex.getMessage());

        return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    // -------------------------------------------------------------------------
    // Fallback PayStream Domain Exception Catch-all
    // -------------------------------------------------------------------------

    @ExceptionHandler(PayStreamException.class)
    public ResponseEntity<ApiResponse<Void>> handlePayStream(
            PayStreamException ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        log.error("Unhandled PayStream exception correlationId={} path={} code={} message={}",
                traceId, getRequestPath(request), ex.getErrorCode(), ex.getMessage(), ex);

        HttpStatus status = mapErrorCodeToStatus(ex.getErrorCode());
        return ResponseEntity
                .status(status)
                .body(ApiResponse.error(ex.getErrorCode(), ex.getMessage(), traceId));
    }

    // -------------------------------------------------------------------------
    // Last-Resort System Error Catch-all (HTTP 500)
    // -------------------------------------------------------------------------

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGeneric(
            Exception ex, HttpServletRequest request) {
        String traceId = resolveCorrelationId(request);
        // Log the complete exception stack trace internally for debugging;
        // NEVER expose the raw exception message or stack trace to the external client.
        log.error("Unhandled system exception correlationId={} path={}",
                traceId, getRequestPath(request), ex);

        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error(
                        ErrorCode.INTERNAL_ERROR,
                        "An internal error occurred. Please reference traceId for support.",
                        traceId));
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static String getRequestPath(HttpServletRequest request) {
        return request != null ? request.getRequestURI() : "unknown";
    }

    private static String resolveCorrelationId(HttpServletRequest request) {
        String id = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (id != null && !id.isBlank() && !"none".equalsIgnoreCase(id)) {
            return id;
        }
        if (request != null) {
            String headerId = request.getHeader(CorrelationIdFilter.HEADER_NAME);
            if (headerId != null && !headerId.isBlank()) {
                return headerId;
            }
        }
        return IdGenerator.generate();
    }

    private static HttpStatus mapErrorCodeToStatus(ErrorCode errorCode) {
        if (errorCode == null) {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
        return switch (errorCode) {
            case VALIDATION_ERROR -> HttpStatus.BAD_REQUEST;
            case RESOURCE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case DUPLICATE_RESOURCE, IDEMPOTENCY_CONFLICT, CONCURRENT_MODIFICATION -> HttpStatus.CONFLICT;
            case AUTH_INVALID, AUTH_EXPIRED -> HttpStatus.UNAUTHORIZED;
            case AUTH_INSUFFICIENT_ROLE -> HttpStatus.FORBIDDEN;
            case FRAUD_BLOCKED -> HttpStatus.PAYMENT_REQUIRED;
            case INSUFFICIENT_FUNDS, INVALID_STATE_TRANSITION -> HttpStatus.UNPROCESSABLE_ENTITY;
            case EXTERNAL_SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }
}
