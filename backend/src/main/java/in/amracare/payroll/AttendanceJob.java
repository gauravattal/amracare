package in.amracare.payroll;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** DEV-078 (EC-52): every `amracare.attendance.check-every` (PT15M), flags open check-ins whose time has come and erases old selfies. */
@Component
class AttendanceJob {
    private static final Logger log = LoggerFactory.getLogger(AttendanceJob.class);
    private final JdbcClient jdbc;
    private final Attendance attendance;

    AttendanceJob(JdbcClient jdbc, Attendance attendance) { this.jdbc = jdbc; this.attendance = attendance; }

    @Scheduled(fixedDelayString = "${amracare.attendance.check-every:PT15M}", initialDelayString = "${amracare.attendance.check-every:PT15M}")
    void run() {
        for (UUID tenant : jdbc.sql("SELECT tenant_id FROM attendance_tenant ORDER BY checked_at NULLS FIRST").query(UUID.class).list()) {
            try { runFor(tenant); }
            catch (RuntimeException e) { log.warn("attendance check failed for hospital {}", tenant, e); }
        }
    }

    int runFor(UUID tenant) { return attendance.checkTenant(tenant); }
}
