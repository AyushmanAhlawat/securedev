package com.securedev.backend.config;

import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.workspace.WorkspaceUpdateConflictException;
import com.securedev.backend.workspace.dto.WorkspaceUpdateConflictResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.util.stream.Collectors;

/**
 * Turns exceptions from controllers into {@link ApiErrorResponse} JSON.
 * Only {@link ResponseStatusException} reasons (written to be safe) reach the client;
 * everything else gets a fixed message. server.error.include-message stays "never" for /error.
 */
@RestControllerAdvice
public class GlobalApiExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalApiExceptionHandler.class);

    static final String UNEXPECTED_ERROR_MESSAGE = "Unexpected server error";

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiErrorResponse> handleResponseStatusException(
            ResponseStatusException responseStatusException, HttpServletRequest request) {
        HttpStatusCode statusCode = responseStatusException.getStatusCode();
        String safeReason = responseStatusException.getReason();
        ResponseEntity<ApiErrorResponse> errorResponse =
                buildErrorResponse(statusCode, safeReason != null ? safeReason : reasonPhraseOf(statusCode), request);
        // Headers the exception carries (e.g. Retry-After on a 429).
        if (responseStatusException.getHeaders().isEmpty()) {
            return errorResponse;
        }
        return ResponseEntity.status(statusCode).headers(responseStatusException.getHeaders()).body(errorResponse.getBody());
    }

    /** @Valid body failed: field names only, never the rejected values. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRequestBody(
            MethodArgumentNotValidException invalidRequestBody, HttpServletRequest request) {
        String invalidFieldNames = invalidRequestBody.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
        String safeMessage = invalidFieldNames.isEmpty()
                ? "Invalid request body"
                : "Invalid value for field(s): " + invalidFieldNames;
        return buildErrorResponse(HttpStatus.BAD_REQUEST, safeMessage, request);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRequestParameters(
            HandlerMethodValidationException invalidRequestParameters, HttpServletRequest request) {
        return buildErrorResponse(HttpStatus.BAD_REQUEST, "Invalid request parameters", request);
    }

    /** Bad JSON, wrong JSON types, unknown fields where rejected: the parser's text is never echoed. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableRequestBody(
            HttpMessageNotReadableException unreadableRequestBody, HttpServletRequest request) {
        return buildErrorResponse(HttpStatus.BAD_REQUEST, "Malformed or unreadable request body", request);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingRequestParameter(
            MissingServletRequestParameterException missingRequestParameter, HttpServletRequest request) {
        return buildErrorResponse(HttpStatus.BAD_REQUEST,
                "Missing request parameter: " + missingRequestParameter.getParameterName(), request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleRequestParameterTypeMismatch(
            MethodArgumentTypeMismatchException parameterTypeMismatch, HttpServletRequest request) {
        return buildErrorResponse(HttpStatus.BAD_REQUEST,
                "Invalid value for parameter: " + parameterTypeMismatch.getName(), request);
    }

    /** Update from the default branch rolled back on conflicts: the paths were filtered to the caller's folder. */
    @ExceptionHandler(WorkspaceUpdateConflictException.class)
    public ResponseEntity<WorkspaceUpdateConflictResponse> handleWorkspaceUpdateConflict(
            WorkspaceUpdateConflictException workspaceUpdateConflict, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new WorkspaceUpdateConflictResponse(
                HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(),
                WorkspaceUpdateConflictException.SAFE_MESSAGE, request.getRequestURI(),
                workspaceUpdateConflict.getVisibleConflictingPaths()));
    }

    /** Docker down or unreachable: the runtime's messages are fixed texts, but a generic one is enough here. */
    @ExceptionHandler(WorkspaceContainerRuntimeException.class)
    public ResponseEntity<ApiErrorResponse> handleWorkspaceRuntimeUnavailable(
            WorkspaceContainerRuntimeException workspaceRuntimeFailure, HttpServletRequest request) {
        return buildErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "The workspace runtime is not available right now",
                request);
    }

    /** Left to Spring Security's own handling (401/403), never turned into a 500. */
    @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
    public void rethrowSecurityException(RuntimeException securityException) {
        throw securityException;
    }

    /**
     * Framework errors (405, 415, unknown route, ...) keep their status with the standard reason phrase;
     * anything else is a 500 whose details stay out of the response and the log (class name only).
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpectedException(Exception unexpectedException,
                                                                      HttpServletRequest request) {
        if (unexpectedException instanceof ErrorResponse frameworkErrorResponse) {
            HttpStatusCode statusCode = frameworkErrorResponse.getStatusCode();
            return buildErrorResponse(statusCode, reasonPhraseOf(statusCode), request);
        }
        LOGGER.error("Unexpected {} on {} {}", unexpectedException.getClass().getName(),
                request.getMethod(), request.getRequestURI());
        return buildErrorResponse(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_ERROR_MESSAGE, request);
    }

    private static ResponseEntity<ApiErrorResponse> buildErrorResponse(HttpStatusCode statusCode, String safeMessage,
                                                                       HttpServletRequest request) {
        return ResponseEntity.status(statusCode).body(new ApiErrorResponse(
                statusCode.value(), reasonPhraseOf(statusCode), safeMessage, request.getRequestURI()));
    }

    private static String reasonPhraseOf(HttpStatusCode statusCode) {
        HttpStatus httpStatus = HttpStatus.resolve(statusCode.value());
        return httpStatus != null ? httpStatus.getReasonPhrase() : "Error";
    }
}
