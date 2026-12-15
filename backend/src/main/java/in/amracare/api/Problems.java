package in.amracare.api;

import in.amracare.shared.RequestContext;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.LinkedHashMap;

/** Writes an RFC 9457 body from a servlet filter, where @RestControllerAdvice cannot help. Same shape as ProblemHandler. */
final class Problems {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private Problems() {}

    static void write(HttpServletResponse res, int status, String code, String title, String detail) throws IOException {
        var body = new LinkedHashMap<String, Object>();
        body.put("type", ProblemHandler.TYPE_BASE + code);
        body.put("title", title);
        body.put("status", status);
        body.put("detail", detail);
        body.put("code", code);
        body.put("requestId", MDC.get(RequestContext.MDC_KEY));
        res.setStatus(status);
        res.setContentType("application/problem+json");
        res.getOutputStream().write(JSON.writeValueAsBytes(body));
    }
}
