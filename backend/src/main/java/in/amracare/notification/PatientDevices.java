package in.amracare.notification;

import in.amracare.identity.PatientUser;
import in.amracare.shared.Ids;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.UserError;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.regex.Pattern;

/**
 * DEV-026A: phones where the patient app is signed in and may receive phone notifications (table patient_device).
 * The phone always comes from the verified patient token, never from the request. A push token moves to the number
 * that signed in last on that phone. Devices are turned off, never deleted.
 */
@Service
public class PatientDevices {
    private static final Pattern EXPO_TOKEN = Pattern.compile("^Expo(nent)?PushToken\\[[A-Za-z0-9_\\-]{1,200}\\]$");
    private final JdbcClient jdbc;

    PatientDevices(JdbcClient jdbc) { this.jdbc = jdbc; }

    record Device(String pushToken, String platform) {}

    @Transactional
    public void register(PatientUser patient, String pushToken, String platform) {
        if (pushToken == null || !EXPO_TOKEN.matcher(pushToken).matches()) throw new UserError("bad-push-token", "Not an Expo push token");
        if (!"android".equals(platform) && !"ios".equals(platform)) throw new UserError("bad-platform", "Platform must be android or ios");
        jdbc.sql("""
            INSERT INTO patient_device (id, phone, user_id, push_token, platform) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (push_token) DO UPDATE SET phone = excluded.phone, user_id = excluded.user_id,
                platform = excluded.platform, last_seen_at = now(), disabled_at = NULL, disabled_reason = NULL""")
            .params(Ids.newId(), patient.phone(), patient.userId(), pushToken, platform).update();
    }

    /** Sign-out on that phone. Only the signed-in number's own device can be turned off. */
    @Transactional
    public void unregister(PatientUser patient, String pushToken) {
        jdbc.sql("UPDATE patient_device SET disabled_at = now(), disabled_reason = 'signed-out' WHERE push_token = ? AND phone = ? AND disabled_at IS NULL")
            .params(pushToken, patient.phone()).update();
    }

    List<Device> active(IndianMobile phone) {
        return jdbc.sql("SELECT push_token, platform FROM patient_device WHERE phone = ? AND disabled_at IS NULL ORDER BY last_seen_at DESC LIMIT 5")
            .param(phone.e164()).query((rs, n) -> new Device(rs.getString(1), rs.getString(2))).list();
    }

    void disable(String pushToken, String reason) {
        jdbc.sql("UPDATE patient_device SET disabled_at = now(), disabled_reason = ? WHERE push_token = ? AND disabled_at IS NULL")
            .params(reason, pushToken).update();
    }
}
