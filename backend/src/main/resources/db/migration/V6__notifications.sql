-- DEV-011: WhatsApp and SMS messages to patients.
--
-- notification_message : every message a hospital asks to send, with its delivery status (row-level security)
-- notification_ref     : provider message id → hospital and message, so delivery webhooks (which carry no
--                        hospital) can update the right row. System table, no row-level security.
-- notification_opt_out : numbers that replied STOP, per channel. Platform-wide because the sender number is
--                        AmraCare's, so a STOP cannot be tied to one hospital. System table, no row-level security.
-- Phone numbers are personal data: only the notification module reads these tables.

CREATE TABLE notification_message (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant(id),
  patient_id         uuid,
  phone              text        NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
  template_code      text        NOT NULL,
  language           text        NOT NULL CHECK (language IN ('en', 'mr', 'hi')),
  category           text        NOT NULL CHECK (category IN ('otp', 'required', 'service', 'marketing')),
  params             jsonb       NOT NULL DEFAULT '{}',
  dedup_key          text,
  throttle_group     text,
  status             text        NOT NULL CHECK (status IN ('queued', 'sent', 'delivered', 'read', 'failed',
                                                            'skipped_opt_out', 'skipped_throttled')),
  channel            text        CHECK (channel IN ('whatsapp', 'sms')),
  provider_id        text,
  fallback_reason    text,                      -- why WhatsApp was not used (EC-63), e.g. 'not-on-whatsapp'
  error              text,
  created_at         timestamptz NOT NULL DEFAULT now(),
  updated_at         timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, dedup_key)
);
CREATE INDEX ON notification_message (tenant_id, phone, throttle_group, created_at);
CREATE INDEX ON notification_message (tenant_id, patient_id, created_at);

ALTER TABLE notification_message ENABLE ROW LEVEL SECURITY;
ALTER TABLE notification_message FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON notification_message
  USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());

CREATE TABLE notification_ref (
  provider_id  text        PRIMARY KEY,
  tenant_id    uuid        NOT NULL,
  message_id   uuid        NOT NULL,
  channel      text        NOT NULL,
  created_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE notification_opt_out (
  phone       text        NOT NULL CHECK (phone ~ '^\+91[6-9][0-9]{9}$'),
  channel     text        NOT NULL CHECK (channel IN ('whatsapp', 'sms')),
  source      text        NOT NULL,          -- 'reply-stop', 'staff', ...
  created_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (phone, channel)
);

GRANT SELECT, INSERT, UPDATE ON notification_message TO amracare_app;
GRANT SELECT, INSERT ON notification_ref TO amracare_app;
GRANT SELECT, INSERT, DELETE ON notification_opt_out TO amracare_app;   -- START removes an opt-out
