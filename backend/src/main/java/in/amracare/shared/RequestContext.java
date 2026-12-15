package in.amracare.shared;

/** Names shared by the web layer, logging and the audit log for the id of the current request. */
public final class RequestContext {
    /** Logging-context (MDC) key holding the current request id. */
    public static final String MDC_KEY = "requestId";
    /** HTTP header carrying the request id in and out. */
    public static final String HEADER = "X-Request-Id";
    private RequestContext() {}
}
