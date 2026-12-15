package in.amracare.audit;

import org.slf4j.MDC;

/** The request id put in the logging context by the web layer (header X-Request-Id), so logs and audit rows match. */
final class RequestIds {
    static final String MDC_KEY = in.amracare.shared.RequestContext.MDC_KEY;
    private RequestIds() {}
    static String current() { return MDC.get(MDC_KEY); }
}
