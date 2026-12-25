package in.amracare.audit;

/** Where audit rows go. JdbcAuditSink in production; tests use an in-memory list. */
public interface AuditSink {
    void write(AuditEntry e);
    void write(AccessEntry e);

    /** DEV-053: a refused attempt that must stay logged although the request's own transaction rolls back. */
    default void writeKept(AuditEntry e) { write(e); }
}
