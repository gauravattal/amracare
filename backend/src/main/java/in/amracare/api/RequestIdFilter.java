package in.amracare.api;

import in.amracare.shared.Ids;
import in.amracare.shared.RequestContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Gives every request an id: the caller's X-Request-Id if it is safe (1-64 letters, digits or dashes),
 * otherwise a new UUIDv7. The id goes into the logging context (so every log line and audit row carries it)
 * and back to the caller in the X-Request-Id response header. Runs before security, so 401s carry it too.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String given = req.getHeader(RequestContext.HEADER);
        String id = given != null && SAFE.matcher(given).matches() ? given : Ids.newId().toString();
        MDC.put(RequestContext.MDC_KEY, id);
        res.setHeader(RequestContext.HEADER, id);
        try {
            chain.doFilter(req, res);
        } finally {
            MDC.remove(RequestContext.MDC_KEY);
        }
    }
}
