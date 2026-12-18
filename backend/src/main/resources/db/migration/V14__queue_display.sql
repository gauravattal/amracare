-- DEV-028: waiting-room displays. A display is a secret link a TV in the waiting room opens without signing in; it
-- shows token numbers only (no names). The link carries a random secret; only its SHA-256 is stored. Handbook 9k.

CREATE TABLE queue_display (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    name          text NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    language      text NOT NULL CHECK (language IN ('en', 'mr', 'hi')),
    announce      boolean NOT NULL DEFAULT true,         -- chime and spoken call when a new token is called
    code_hash     text NOT NULL UNIQUE CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    created_at    timestamptz NOT NULL DEFAULT now(),
    created_by    text NOT NULL,
    revoked_at    timestamptz,
    revoked_by    text,
    last_seen_at  timestamptz
);
CREATE INDEX queue_display_tenant ON queue_display (tenant_id, facility_id);

ALTER TABLE queue_display ENABLE ROW LEVEL SECURITY;
ALTER TABLE queue_display FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON queue_display
    USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
-- The board looks a display up by its link before it knows the hospital: only the row whose hash matches
-- app.display_code (set from the link by DisplayBoard alone) can be read, and only its last_seen_at changed.
CREATE POLICY display_by_code ON queue_display FOR SELECT
    USING (code_hash = nullif(current_setting('app.display_code', true), ''));
CREATE POLICY display_seen_by_code ON queue_display FOR UPDATE
    USING (code_hash = nullif(current_setting('app.display_code', true), ''))
    WITH CHECK (code_hash = nullif(current_setting('app.display_code', true), ''));
GRANT SELECT, INSERT ON queue_display TO amracare_app;
GRANT UPDATE (revoked_at, revoked_by, last_seen_at) ON queue_display TO amracare_app;
