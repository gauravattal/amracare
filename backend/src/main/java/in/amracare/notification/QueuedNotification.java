package in.amracare.notification;

import java.util.UUID;

/** Answer of Notifications.send: the message id and its status at that moment ("queued" or "skipped_throttled"). */
public record QueuedNotification(UUID id, String status) {}
