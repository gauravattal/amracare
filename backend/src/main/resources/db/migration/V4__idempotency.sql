-- Stops a double tap or a network retry from saving something twice (DEV-005, idempotency keys).
-- The app sends an Idempotency-Key header with each saving request. The first request with a key is run and its
-- response kept here; a repeat with the same key and the same body gets the kept response instead of running again.
-- Rows are technical, not records: a cleanup job (as owner) removes rows older than 48 hours.

CREATE TABLE idempotency_key (
  tenant_id        uuid        NOT NULL,
  user_id          text        NOT NULL,
  key              text        NOT NULL CHECK (key ~ '^[A-Za-z0-9_-]{8,128}$'),
  request_hash     text        NOT NULL,            -- SHA-256 of method, path, query and body
  method           text        NOT NULL,
  path             text        NOT NULL,
  state            text        NOT NULL CHECK (state IN ('in_progress', 'completed', 'failed')),
  response_status  int,
  response_type    text,
  response_body    bytea,
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, user_id, key)
);
CREATE INDEX ON idempotency_key (created_at);

ALTER TABLE idempotency_key ENABLE ROW LEVEL SECURITY;
ALTER TABLE idempotency_key FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON idempotency_key
  USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());

GRANT SELECT, INSERT, UPDATE ON idempotency_key TO amracare_app;
