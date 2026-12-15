package in.amracare.audit;

/** Where audit rows go. JdbcAuditSink in production; tests use an in-memory list. */
public interface AuditSink {
    void write(AuditEntry e);
    void write(AccessEntry e);
}
