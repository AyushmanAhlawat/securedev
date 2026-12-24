package com.securedev.backend.config;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Errors that never reach a controller (thrown in a filter, e.g. the session store; Tomcat's own errors) answer with
 * the same JSON body as GlobalApiExceptionHandler, never Spring's Whitelabel HTML page, whatever the browser asks for.
 * The store being unreachable (Redis) is a 503 that says so; everything else keeps a fixed text.
 */
@RestController
public class ApiErrorController implements ErrorController {

    static final String STORE_UNAVAILABLE_MESSAGE =
            "SecureDev cannot reach its session store right now. Please try again in a moment.";

    @RequestMapping("${server.error.path:/error}") // any Accept: always JSON (a browser asks for HTML)
    public ResponseEntity<ApiErrorResponse> error(HttpServletRequest request) {
        HttpStatus status = statusOf(request);
        String message = status.is5xxServerError() ? GlobalApiExceptionHandler.UNEXPECTED_ERROR_MESSAGE : status.getReasonPhrase();
        if (status == HttpStatus.INTERNAL_SERVER_ERROR
                && causedByStore((Throwable) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION))) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            message = STORE_UNAVAILABLE_MESSAGE;
        }
        Object path = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(new ApiErrorResponse(
                status.value(), status.getReasonPhrase(), message, path instanceof String text ? text : request.getRequestURI()));
    }

    private static HttpStatus statusOf(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        HttpStatus status = code instanceof Integer value ? HttpStatus.resolve(value) : null;
        return status == null ? HttpStatus.INTERNAL_SERVER_ERROR : status;
    }

    /** Redis (Spring Data Redis or the Lettuce client) anywhere in the cause chain. */
    static boolean causedByStore(Throwable failure) {
        for (Throwable cause = failure; cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            String type = cause.getClass().getName();
            if (type.startsWith("org.springframework.data.redis.") || type.startsWith("io.lettuce.")) {
                return true;
            }
        }
        return false;
    }
}
