package in.amracare.api;

import in.amracare.identity.Access;
import in.amracare.identity.TokenClaims;
import in.amracare.shared.RequestContext;
import in.amracare.shared.UserError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.util.Map;
import java.util.TreeMap;

/**
 * Every error leaves the API as RFC 9457 problem JSON (Content-Type application/problem+json):
 *   { "type": "https://amracare.in/problems/<code>", "title", "status", "detail", "code", "requestId", ... }
 * Staff see "detail", so it is plain words. Internal details (stack traces, SQL) never leave the server;
 * a 500 carries only the requestId, which matches the server log line.
 */
@RestControllerAdvice
public class ProblemHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);
    static final String TYPE_BASE = "https://amracare.in/problems/";

    @ExceptionHandler(Access.Denied.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    ProblemDetail denied(Access.Denied e) {
        ProblemDetail p = problem(HttpStatus.FORBIDDEN, "forbidden", "Not allowed",
                "Your role does not allow this action at this branch.");
        p.setProperty("permission", e.permission.name());
        return p;
    }

    @ExceptionHandler(TokenClaims.InvalidToken.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    ProblemDetail badToken(TokenClaims.InvalidToken e) {
        log.warn("refused token: {}", e.getMessage());
        return problem(HttpStatus.UNAUTHORIZED, "sign-in-again", "Sign in again",
                "Your login is missing hospital, branch or role details. Sign out and sign in again.");
    }

    @ExceptionHandler(IdempotencyKeyRequired.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ProblemDetail keyRequired(IdempotencyKeyRequired e) {
        return problem(HttpStatus.BAD_REQUEST, "idempotency-key-required", "Bad request",
                "This request must carry an Idempotency-Key header, so a double tap cannot save it twice.");
    }

    /** DEV-033: an upload above spring.servlet.multipart limits (lab results: 10 MB). */
    @Override
    protected org.springframework.http.ResponseEntity<Object> handleMaxUploadSizeExceededException(
            org.springframework.web.multipart.MaxUploadSizeExceededException ex, org.springframework.http.HttpHeaders headers,
            org.springframework.http.HttpStatusCode status, org.springframework.web.context.request.WebRequest request) {
        return org.springframework.http.ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
            .body(problem(HttpStatus.CONTENT_TOO_LARGE, "too-large", "Too large", "The file is larger than 10 MB."));
    }

    @ExceptionHandler(in.amracare.shared.Refused.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    ProblemDetail refused(in.amracare.shared.Refused e) {
        return problem(HttpStatus.FORBIDDEN, e.code(), "Not allowed", e.getMessage());
    }

    @ExceptionHandler(UserError.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
    ProblemDetail userError(UserError e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, e.code(), "Cannot do this", e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    ProblemDetail unexpected(Exception e) {
        log.error("unexpected error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "server-error", "Something went wrong",
                "Please try again. If it keeps happening, tell support the request id.");
    }

    /** Bean-validation failures on @Valid request bodies: 400 with one message per field. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e, HttpHeaders headers,
                                                                  HttpStatusCode status, WebRequest request) {
        ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "invalid-input", "Check the form", "Some fields need correcting.");
        Map<String, String> fields = new TreeMap<>();
        e.getBindingResult().getFieldErrors().forEach(f -> fields.putIfAbsent(f.getField(), f.getDefaultMessage()));
        p.setProperty("fields", fields);
        return ResponseEntity.badRequest().body(p);
    }

    /** Framework errors (404, 405, unreadable JSON, ...) keep Spring's status but get our type, code and requestId. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (body instanceof ProblemDetail p && (p.getProperties() == null || !p.getProperties().containsKey("code"))) {
            String code = "http-" + status.value();
            p.setType(URI.create(TYPE_BASE + code));
            p.setProperty("code", code);
            p.setProperty("requestId", MDC.get(RequestContext.MDC_KEY));
        }
        return super.createResponseEntity(body, headers, status, request);
    }

    static ProblemDetail problem(HttpStatus status, String code, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setType(URI.create(TYPE_BASE + code));
        p.setTitle(title);
        p.setProperty("code", code);
        p.setProperty("requestId", MDC.get(RequestContext.MDC_KEY));
        return p;
    }
}
