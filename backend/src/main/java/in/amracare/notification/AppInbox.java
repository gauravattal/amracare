package in.amracare.notification;

import in.amracare.identity.PatientUser;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * DEV-026A: the patient app's Messages screen. Reads app_message through the policy app_message_by_verified_phone:
 * app.patient_phone is set here only from the verified patient token (PatientUser), never from a request, so a
 * patient sees their own number's messages from every hospital and nothing else, and may only mark them read.
 */
@Service
public class AppInbox {
    public record Message(@Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String hospital,
                          @Schema(requiredMode = REQUIRED) String body, @Schema(requiredMode = REQUIRED) String templateCode,
                          @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(description = "null while unread") Instant readAt) {}
    public record Inbox(@Schema(requiredMode = REQUIRED) List<Message> messages, int unread) {}

    private final JdbcClient jdbc;
    AppInbox(JdbcClient jdbc) { this.jdbc = jdbc; }

    private void asPatient(PatientUser p) {
        jdbc.sql("SELECT set_config('app.patient_phone', ?, true)").param(p.phone()).query(String.class).single();
    }

    @Transactional
    public Inbox list(PatientUser patient, int limit) {
        asPatient(patient);
        List<Message> list = jdbc.sql("""
                SELECT id, hospital, body, template_code, created_at, read_at FROM app_message
                WHERE phone = ? ORDER BY created_at DESC, id LIMIT ?""")
            .params(patient.phone(), Math.max(1, Math.min(limit, 200)))
            .query((rs, n) -> new Message(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5).toInstant(), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant()))
            .list();
        int unread = jdbc.sql("SELECT count(*) FROM app_message WHERE phone = ? AND read_at IS NULL")
            .param(patient.phone()).query(Integer.class).single();
        return new Inbox(list, unread);
    }

    /** Marks one message (or, with id null, all of them) read. Someone else's message is simply not found. */
    @Transactional
    public int markRead(PatientUser patient, UUID id) {
        asPatient(patient);
        if (id == null)
            return jdbc.sql("UPDATE app_message SET read_at = now() WHERE phone = ? AND read_at IS NULL").param(patient.phone()).update();
        return jdbc.sql("UPDATE app_message SET read_at = coalesce(read_at, now()) WHERE id = ? AND phone = ?")
            .params(id, patient.phone()).update();
    }
}
