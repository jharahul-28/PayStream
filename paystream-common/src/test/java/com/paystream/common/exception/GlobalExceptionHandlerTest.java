package com.paystream.common.exception;

import com.paystream.common.api.ApiResponse;
import com.paystream.common.constant.ErrorCode;
import com.paystream.common.filter.CorrelationIdFilter;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.BufferedReader;
import java.lang.reflect.Method;
import java.security.Principal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GlobalExceptionHandler Tests")
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private TestHttpRequest request;

    @BeforeEach
    void setUp() {
        MDC.clear();
        request = new TestHttpRequest("/api/v1/payments");
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    // -------------------------------------------------------------------------
    // Request Validation Errors (HTTP 400)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("handleValidation returns 400 Bad Request with PS-1001")
    void handleValidation_returnsBadRequest() {
        request.setHeader(CorrelationIdFilter.HEADER_NAME, "trace-123");
        MDC.put(CorrelationIdFilter.MDC_KEY, "trace-123");
        ValidationException ex = new ValidationException("Amount must be positive");

        ResponseEntity<ApiResponse<Void>> response = handler.handleValidation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().success()).isFalse();
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR.getCode());
        assertThat(response.getBody().errorMessage()).isEqualTo("Amount must be positive");
        assertThat(response.getBody().traceId()).isEqualTo("trace-123");
    }

    @Test
    @DisplayName("handleMethodArgumentNotValid combines all field errors into 400")
    void handleMethodArgumentNotValid_combinesFieldErrors() throws Exception {
        request.setHeader(CorrelationIdFilter.HEADER_NAME, "trace-val");
        MDC.put(CorrelationIdFilter.MDC_KEY, "trace-val");
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "paymentRequest");
        bindingResult.addError(new FieldError("paymentRequest", "currency", "Currency is required"));
        bindingResult.addError(new FieldError("paymentRequest", "amount", "Amount must be positive"));

        Method method = this.getClass().getDeclaredMethod("setUp");
        MethodParameter param = new MethodParameter(method, -1);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(param, bindingResult);

        ResponseEntity<ApiResponse<Void>> response = handler.handleMethodArgumentNotValid(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR.getCode());
        assertThat(response.getBody().errorMessage()).contains("Currency is required", "Amount must be positive");
        assertThat(response.getBody().traceId()).isEqualTo("trace-val");
    }

    @Test
    @DisplayName("handleHttpMessageNotReadable returns 400 Bad Request for unreadable JSON")
    void handleHttpMessageNotReadable_returnsBadRequest() {
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException("Required request body is missing");

        ResponseEntity<ApiResponse<Void>> response = handler.handleHttpMessageNotReadable(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR.getCode());
        assertThat(response.getBody().errorMessage()).isEqualTo("Malformed or unreadable JSON request body");
    }

    @Test
    @DisplayName("handleTypeMismatch returns 400 with expected type details")
    void handleTypeMismatch_returnsBadRequest() {
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
                "abc", Long.class, "amount", null, null);

        ResponseEntity<ApiResponse<Void>> response = handler.handleTypeMismatch(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR.getCode());
        assertThat(response.getBody().errorMessage()).contains("amount", "Long");
    }

    @Test
    @DisplayName("handleMissingParameter returns 400 with missing parameter name")
    void handleMissingParameter_returnsBadRequest() {
        MissingServletRequestParameterException ex =
                new MissingServletRequestParameterException("userId", "String");

        ResponseEntity<ApiResponse<Void>> response = handler.handleMissingParameter(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR.getCode());
        assertThat(response.getBody().errorMessage()).contains("userId");
    }

    // -------------------------------------------------------------------------
    // Protocol Errors (405, 415)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("handleMethodNotSupported returns 405 Method Not Allowed")
    void handleMethodNotSupported_returnsMethodNotAllowed() {
        HttpRequestMethodNotSupportedException ex =
                new HttpRequestMethodNotSupportedException("POST");

        ResponseEntity<ApiResponse<Void>> response = handler.handleMethodNotSupported(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorMessage()).contains("POST");
    }

    @Test
    @DisplayName("handleMediaTypeNotSupported returns 415 Unsupported Media Type")
    void handleMediaTypeNotSupported_returnsUnsupportedMediaType() {
        HttpMediaTypeNotSupportedException ex =
                new HttpMediaTypeNotSupportedException(MediaType.APPLICATION_XML, List.of(MediaType.APPLICATION_JSON));

        ResponseEntity<ApiResponse<Void>> response = handler.handleMediaTypeNotSupported(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().errorMessage()).contains(MediaType.APPLICATION_XML_VALUE);
    }

    // -------------------------------------------------------------------------
    // Auth Errors (401, 403)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("handleAuth returns 401 for expired or invalid tokens and 403 for insufficient role")
    void handleAuth_returnsAppropriateAuthStatus() {
        AuthException invalid = AuthException.invalid("malformed signature");
        ResponseEntity<ApiResponse<Void>> r1 = handler.handleAuth(invalid, request);
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(r1.getBody().errorCode()).isEqualTo(ErrorCode.AUTH_INVALID.getCode());

        AuthException expired = AuthException.expired();
        ResponseEntity<ApiResponse<Void>> r2 = handler.handleAuth(expired, request);
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(r2.getBody().errorCode()).isEqualTo(ErrorCode.AUTH_EXPIRED.getCode());

        AuthException forbidden = AuthException.insufficientRole("ADMIN");
        ResponseEntity<ApiResponse<Void>> r3 = handler.handleAuth(forbidden, request);
        assertThat(r3.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(r3.getBody().errorCode()).isEqualTo(ErrorCode.AUTH_INSUFFICIENT_ROLE.getCode());
    }

    // -------------------------------------------------------------------------
    // Resource Errors (404, 409)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("handleNotFound returns 404 with PS-1002")
    void handleNotFound_returnsNotFound() {
        ResourceNotFoundException ex = new ResourceNotFoundException("Payment", "PAY-999");
        ResponseEntity<ApiResponse<Void>> response = handler.handleNotFound(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode());
        assertThat(response.getBody().errorMessage()).contains("PAY-999");
    }

    @Test
    @DisplayName("handleDuplicate returns 409 Conflict with PS-1003")
    void handleDuplicate_returnsConflict() {
        DuplicateResourceException ex = new DuplicateResourceException("Account already exists");
        ResponseEntity<ApiResponse<Void>> response = handler.handleDuplicate(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.DUPLICATE_RESOURCE.getCode());
    }

    // -------------------------------------------------------------------------
    // Financial Domain Errors (402, 422)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("handleInsufficientFunds returns 422 with PS-2001 and details")
    void handleInsufficientFunds_returnsUnprocessableEntity() {
        InsufficientFundsException ex = new InsufficientFundsException(5000L, 10000L);
        ResponseEntity<ApiResponse<Void>> response = handler.handleInsufficientFunds(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS.getCode());
        assertThat(response.getBody().errorMessage()).contains("balance=5000", "requested=10000");
    }

    @Test
    @DisplayName("handleFraudBlocked returns 402 Payment Required with PS-2002")
    void handleFraudBlocked_returnsPaymentRequired() {
        FraudBlockedException ex = new FraudBlockedException("TX-1234");
        ResponseEntity<ApiResponse<Void>> response = handler.handleFraudBlocked(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.FRAUD_BLOCKED.getCode());
        assertThat(response.getBody().errorMessage()).contains("TX-1234");
    }

    @Test
    @DisplayName("handleDomain returns 422 with PS-2004")
    void handleDomain_returnsUnprocessableEntity() {
        DomainException ex = new DomainException("Cannot cancel completed payment");
        ResponseEntity<ApiResponse<Void>> response = handler.handleDomain(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION.getCode());
    }

    // -------------------------------------------------------------------------
    // External Service (503)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("handleExternal returns 503 Service Unavailable with PS-5002")
    void handleExternal_returnsServiceUnavailable() {
        ExternalServiceException ex = new ExternalServiceException("ledger-service", "Connection timed out");
        ResponseEntity<ApiResponse<Void>> response = handler.handleExternal(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.EXTERNAL_SERVICE_UNAVAILABLE.getCode());
        assertThat(response.getBody().errorMessage()).contains("ledger-service");
    }

    // -------------------------------------------------------------------------
    // Unhandled Exceptions (500) — Security & Information Leakage Prevention
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("handleGeneric sanitizes error message, masks stack trace, and retains traceId")
    void handleGeneric_sanitizesInternalMessageAndMasksStackTrace() {
        request.setHeader(CorrelationIdFilter.HEADER_NAME, "sec-trace-999");
        MDC.put(CorrelationIdFilter.MDC_KEY, "sec-trace-999");
        NullPointerException npe = new NullPointerException("Null pointer in org.hibernate.internal.SessionImpl: line 42");

        ResponseEntity<ApiResponse<Void>> response = handler.handleGeneric(npe, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().success()).isFalse();
        assertThat(response.getBody().errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR.getCode());
        // CRITICAL SECURITY ASSERTION: Internal stack trace or class detail must NEVER leak to the client
        assertThat(response.getBody().errorMessage())
                .doesNotContain("Null pointer", "org.hibernate", "SessionImpl", "line 42")
                .contains("An internal error occurred");
        assertThat(response.getBody().traceId()).isEqualTo("sec-trace-999");
    }

    @Test
    @DisplayName("Correlation ID falls back to header if MDC is empty, or generates valid ULID")
    void correlationId_fallsBackToHeaderOrGeneratesUlid() {
        request.setHeader(CorrelationIdFilter.HEADER_NAME, "header-corr-id");

        ResponseEntity<ApiResponse<Void>> response = handler.handleGeneric(new RuntimeException("err"), request);
        assertThat(response.getBody().traceId()).isEqualTo("header-corr-id");

        request.setHeader(CorrelationIdFilter.HEADER_NAME, null);
        ResponseEntity<ApiResponse<Void>> response2 = handler.handleGeneric(new RuntimeException("err"), request);
        assertThat(response2.getBody().traceId())
                .isNotNull()
                .hasSize(26); // Valid 26-char ULID
    }

    // -------------------------------------------------------------------------
    // Lightweight Test Request Stub (Zero reflection/agent dependencies)
    // -------------------------------------------------------------------------

    static class TestHttpRequest implements HttpServletRequest {
        private final String uri;
        private final Map<String, String> headers = new HashMap<>();

        TestHttpRequest(String uri) {
            this.uri = uri;
        }

        void setHeader(String name, String value) {
            if (value != null) {
                headers.put(name, value);
            } else {
                headers.remove(name);
            }
        }

        @Override public String getRequestURI() { return uri; }
        @Override public String getHeader(String name) { return headers.get(name); }

        // Minimal stubs for remaining interface methods
        @Override public String getAuthType() { return null; }
        @Override public Cookie[] getCookies() { return new Cookie[0]; }
        @Override public long getDateHeader(String name) { return 0; }
        @Override public Enumeration<String> getHeaders(String name) {
            String val = headers.get(name);
            return val != null ? Collections.enumeration(List.of(val)) : Collections.emptyEnumeration();
        }
        @Override public Enumeration<String> getHeaderNames() { return Collections.enumeration(headers.keySet()); }
        @Override public int getIntHeader(String name) { return 0; }
        @Override public String getMethod() { return "GET"; }
        @Override public String getPathInfo() { return null; }
        @Override public String getPathTranslated() { return null; }
        @Override public String getContextPath() { return ""; }
        @Override public String getQueryString() { return null; }
        @Override public String getRemoteUser() { return null; }
        @Override public boolean isUserInRole(String role) { return false; }
        @Override public Principal getUserPrincipal() { return null; }
        @Override public String getRequestedSessionId() { return null; }
        @Override public StringBuffer getRequestURL() { return new StringBuffer(uri); }
        @Override public String getServletPath() { return uri; }
        @Override public HttpSession getSession(boolean create) { return null; }
        @Override public HttpSession getSession() { return null; }
        @Override public String changeSessionId() { return null; }
        @Override public boolean isRequestedSessionIdValid() { return false; }
        @Override public boolean isRequestedSessionIdFromCookie() { return false; }
        @Override public boolean isRequestedSessionIdFromURL() { return false; }
        @Override public boolean authenticate(HttpServletResponse response) { return false; }
        @Override public void login(String username, String password) {}
        @Override public void logout() {}
        @Override public Collection<Part> getParts() { return Collections.emptyList(); }
        @Override public Part getPart(String name) { return null; }
        @Override public <T extends HttpUpgradeHandler> T upgrade(Class<T> httpUpgradeHandlerClass) { return null; }
        @Override public Object getAttribute(String name) { return null; }
        @Override public Enumeration<String> getAttributeNames() { return Collections.emptyEnumeration(); }
        @Override public String getCharacterEncoding() { return "UTF-8"; }
        @Override public void setCharacterEncoding(String env) {}
        @Override public int getContentLength() { return 0; }
        @Override public long getContentLengthLong() { return 0; }
        @Override public String getContentType() { return "application/json"; }
        @Override public ServletInputStream getInputStream() { return null; }
        @Override public String getParameter(String name) { return null; }
        @Override public Enumeration<String> getParameterNames() { return Collections.emptyEnumeration(); }
        @Override public String[] getParameterValues(String name) { return new String[0]; }
        @Override public Map<String, String[]> getParameterMap() { return Collections.emptyMap(); }
        @Override public String getProtocol() { return "HTTP/1.1"; }
        @Override public String getScheme() { return "http"; }
        @Override public String getServerName() { return "localhost"; }
        @Override public int getServerPort() { return 8080; }
        @Override public BufferedReader getReader() { return null; }
        @Override public String getRemoteAddr() { return "127.0.0.1"; }
        @Override public String getRemoteHost() { return "localhost"; }
        @Override public void setAttribute(String name, Object o) {}
        @Override public void removeAttribute(String name) {}
        @Override public Locale getLocale() { return Locale.ENGLISH; }
        @Override public Enumeration<Locale> getLocales() { return Collections.emptyEnumeration(); }
        @Override public boolean isSecure() { return false; }
        @Override public RequestDispatcher getRequestDispatcher(String path) { return null; }
        @Override public int getRemotePort() { return 0; }
        @Override public String getLocalName() { return null; }
        @Override public String getLocalAddr() { return null; }
        @Override public int getLocalPort() { return 0; }
        @Override public ServletContext getServletContext() { return null; }
        @Override public AsyncContext startAsync() { return null; }
        @Override public AsyncContext startAsync(ServletRequest req, ServletResponse res) { return null; }
        @Override public boolean isAsyncStarted() { return false; }
        @Override public boolean isAsyncSupported() { return false; }
        @Override public AsyncContext getAsyncContext() { return null; }
        @Override public DispatcherType getDispatcherType() { return DispatcherType.REQUEST; }
        @Override public String getRequestId() { return null; }
        @Override public String getProtocolRequestId() { return null; }
        @Override public ServletConnection getServletConnection() { return null; }
    }
}
