package in.amracare.notification;

import java.util.List;
import java.util.Map;

/**
 * Sends phone notifications to the patient app (DEV-026A). Implementations: ExpoPushGateway (Expo's free push
 * service, which passes them to Google FCM and Apple APNs) and FakePushGateway (tests, CI).
 * A temporary problem (network, Expo down) throws; the app inbox row is already saved, so the patient still sees the
 * message when they open the app.
 */
interface PushGateway {
    record Push(String token, String phone, String title, String body, Map<String, String> data) {}

    sealed interface Result {
        record Ok(String ticketId) implements Result {}
        /** The app was removed or signed out on that phone: turn the device off. */
        record Gone(String reason) implements Result {}
        record Failed(String reason) implements Result {}
    }

    /** One result per push, in the same order. */
    List<Result> send(List<Push> pushes);
}
