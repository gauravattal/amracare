package in.amracare.notification;

import in.amracare.shared.IndianMobile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** STOP and START per number and channel (EC-64). Platform-wide: see V6__notifications.sql. */
@Component
class OptOuts {
    private final JdbcClient jdbc;
    OptOuts(JdbcClient jdbc) { this.jdbc = jdbc; }

    boolean optedOut(IndianMobile phone, Channel channel) {
        return jdbc.sql("SELECT count(*) FROM notification_opt_out WHERE phone = ? AND channel = ?")
            .params(phone.e164(), channel.code()).query(Long.class).single() > 0;
    }

    /** STOP on any channel: used for MARKETING, which a patient who said STOP anywhere should not get at all. */
    boolean optedOutAnywhere(IndianMobile phone) {
        return jdbc.sql("SELECT count(*) FROM notification_opt_out WHERE phone = ?").param(phone.e164()).query(Long.class).single() > 0;
    }

    @Transactional
    void optOut(IndianMobile phone, Channel channel, String source) {
        jdbc.sql("INSERT INTO notification_opt_out (phone, channel, source) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
            .params(phone.e164(), channel.code(), source).update();
    }

    @Transactional
    void optIn(IndianMobile phone, Channel channel) {
        jdbc.sql("DELETE FROM notification_opt_out WHERE phone = ? AND channel = ?").params(phone.e164(), channel.code()).update();
    }
}
