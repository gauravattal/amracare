package in.amracare.notification;

import java.util.UUID;

/** Internal event: a message row was saved and should be delivered after commit. Ids only, no phone number. */
record NotificationQueued(UUID messageId, UUID tenantId) {}
