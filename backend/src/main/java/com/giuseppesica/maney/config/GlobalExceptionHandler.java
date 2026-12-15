package com.giuseppesica.maney.config;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.ForbiddenException;
import com.giuseppesica.maney.common.exception.InvalidCredentialsException;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.common.exception.ServiceUnavailableException;
import com.giuseppesica.maney.common.exception.TooManyRequestsException;
import com.giuseppesica.maney.common.exception.UnauthorizedException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns exceptions into RFC 9457 problem responses: {@code {type, title, status, detail, instance}}, plus a
 * {@code code} property ({@link ErrorCode}) when the exception carries one, and any extra properties it carries
 * (e.g. {@code rowNumber}).
 * Spring's own errors (malformed JSON, wrong method, missing parameter...) are handled by the parent class
 * and also come back as problems with the right 4xx status instead of a 500.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail handleNotFound(NotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(ForbiddenException.class)
    public ProblemDetail handleForbidden(ForbiddenException ex) {
        return problem(HttpStatus.FORBIDDEN, ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler({UnauthorizedException.class, InvalidCredentialsException.class})
    public ProblemDetail handleUnauthorized(RuntimeException ex) {
        return problem(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    public ProblemDetail handleConflict(ConflictException ex) {
        return withProperties(problem(HttpStatus.CONFLICT, ex.getMessage(), ex.getCode()), ex.getProperties());
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ProblemDetail handleTooManyRequests(TooManyRequestsException ex) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
    }

    @ExceptionHandler(ServiceUnavailableException.class)
    public ProblemDetail handleServiceUnavailable(ServiceUnavailableException ex) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), ex.getCode());
    }

    /** Business-rule violations. {@link IllegalArgumentException} is still thrown by older services. */
    @ExceptionHandler({BadRequestException.class, IllegalArgumentException.class})
    public ProblemDetail handleBadRequest(RuntimeException ex) {
        if (ex instanceof BadRequestException badRequest) {
            return withProperties(
                    problem(HttpStatus.BAD_REQUEST, ex.getMessage(), badRequest.getCode()), badRequest.getProperties());
        }
        return problem(HttpStatus.BAD_REQUEST, ex.getMessage(), null);
    }

    /** A database constraint failed, e.g. a duplicate account name. The SQL details are logged, not returned. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrity(DataIntegrityViolationException ex) {
        log.warn("Data integrity violation: {}", ex.getMostSpecificCause().getMessage());
        return problem(HttpStatus.CONFLICT, "The data conflicts with an existing record", ErrorCode.DATA_CONFLICT);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }

    /** Bean-validation failures: adds a {@code fieldErrors} map ({@code field -> message}) to the problem. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult()
                .getFieldErrors()
                .forEach(error -> fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage()));
        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "Validation failed", ErrorCode.VALIDATION);
        body.setProperty("fieldErrors", fieldErrors);
        return ResponseEntity.badRequest().body(body);
    }

    private static ProblemDetail problem(HttpStatus status, String detail) {
        return ProblemDetail.forStatusAndDetail(status, detail);
    }

    private static ProblemDetail problem(HttpStatus status, String detail, ErrorCode code) {
        ProblemDetail body = problem(status, detail);
        if (code != null) {
            body.setProperty("code", code.name());
        }
        return body;
    }

    private static ProblemDetail withProperties(ProblemDetail body, Map<String, Object> properties) {
        properties.forEach(body::setProperty);
        return body;
    }
}
