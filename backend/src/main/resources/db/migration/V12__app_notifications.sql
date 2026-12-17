-- App notifications (DEV-026A): messages reach patients in the AmraCare app, free, before any paid channel.
-- Handbook section 9c (App first).

-- New delivery outcomes: 'app' channel, and 'skipped_no_app' when the patient has no app and the hospital pays for
-- no other channel.
ALTER TABLE notification_message DROP CONSTRAINT notification_message_status_check;
ALTER TABLE notification_message ADD CONSTRAINT notification_message_status_check
    CHECK (status IN ('queued', 'sent', 'delivered', 'read', 'failed', 'skipped_opt_out', 'skipped_throttled', 'skipped_no_app'));
ALTER TABLE notification_message DROP CONSTRAINT notification_message_channel_check;
ALTER TABLE notification_message ADD CONSTRAINT notification_message_channel_check
    CHECK (channel IN ('whatsapp', 'sms', 'app'));

-- What a hospital pays for when a patient has no app. No row = 'NONE' (nothing; staff tell the patient).
CREATE TABLE notification_setting (
    tenant_id   uuid PRIMARY KEY REFERENCES tenant(id),
    fallback    text NOT NULL CHECK (fallback IN ('NONE', 'SMS', 'WHATSAPP_SMS')),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    updated_by  text NOT NULL
);
ALTER TABLE notification_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE notification_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification_setting
    USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT, UPDATE ON notification_setting TO amracare_app;

-- Phones with the patient app signed in and a push token. Platform-wide like notification_opt_out (one app login per
-- mobile number serves every hospital), no row-level security; only the notification module reads it.
-- Turned off (disabled_at), never deleted: on sign-out, or when Expo answers DeviceNotRegistered (app removed).
CREATE TABLE patient_device (
    id               uuid PRIMARY KEY,
    phone            text NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
    user_id          text NOT NULL,
    push_token       text NOT NULL UNIQUE,
    platform         text NOT NULL CHECK (platform IN ('android', 'ios')),
    created_at       timestamptz NOT NULL DEFAULT now(),
    last_seen_at     timestamptz NOT NULL DEFAULT now(),
    disabled_at      timestamptz,
    disabled_reason  text
);
CREATE INDEX patient_device_phone ON patient_device (phone) WHERE disabled_at IS NULL;
GRANT SELECT, INSERT, UPDATE ON patient_device TO amracare_app;

-- The app's inbox: one row per message shown in the app. Hospital-scoped like every patient message; the patient
-- app reads its own number's messages (from any hospital) and may only mark them read.
CREATE TABLE app_message (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    notification_id  uuid NOT NULL,
    patient_id       uuid,
    phone            text NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
    hospital         text NOT NULL,
    template_code    text NOT NULL,
    category         text NOT NULL,
    body             text NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now(),
    read_at          timestamptz,
    push_status      text,
    UNIQUE (notification_id)
);
CREATE INDEX app_message_phone ON app_message (phone, created_at DESC);
ALTER TABLE app_message ENABLE ROW LEVEL SECURITY;
ALTER TABLE app_message FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON app_message
    USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
CREATE POLICY app_message_by_verified_phone ON app_message FOR SELECT
    USING (phone = nullif(current_setting('app.patient_phone', true), ''));
CREATE POLICY app_message_read_by_verified_phone ON app_message FOR UPDATE
    USING (phone = nullif(current_setting('app.patient_phone', true), ''))
    WITH CHECK (phone = nullif(current_setting('app.patient_phone', true), ''));
GRANT SELECT, INSERT ON app_message TO amracare_app;
GRANT UPDATE (read_at, push_status) ON app_message TO amracare_app;   -- nothing else of a message can change
