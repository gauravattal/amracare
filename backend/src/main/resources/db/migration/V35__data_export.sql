-- DEV-049 (EC-69, handbook 9af): bulk export of patient data. Owners only, a reason every time, the file watermarked,
-- and an alert to the owner's alert mobile before anything can be downloaded.

-- where export alerts go: set by an owner before the first export; changing it alerts the old and the new number
CREATE TABLE export_setting (
    tenant_id     uuid PRIMARY KEY REFERENCES tenant(id),
    alert_name    text NOT NULL CHECK (length(alert_name) BETWEEN 1 AND 100),
    alert_phone   text NOT NULL CHECK (alert_phone ~ '^\+91[6-9][0-9]{9}$'),
    alert_lang    text NOT NULL CHECK (alert_lang IN ('en', 'mr', 'hi')),
    updated_at    timestamptz NOT NULL,
    updated_by    text NOT NULL,
    updated_name  text NOT NULL
);
ALTER TABLE export_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE export_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON export_setting USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON export_setting TO amracare_app;
GRANT UPDATE (alert_name, alert_phone, alert_lang, updated_at, updated_by, updated_name) ON export_setting TO amracare_app;

-- one export: what, why, by whom, where the alert went; downloaded once, within 15 minutes, by the person who asked
CREATE TABLE data_export (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    ref            text NOT NULL UNIQUE CHECK (ref ~ '^[A-Z2-9]{8}$'),             -- the watermark on every row
    kind           text NOT NULL CHECK (kind IN ('PATIENTS')),
    with_contact   boolean NOT NULL,                                               -- mobile and locality included
    facility_id    uuid REFERENCES facility(id),                                   -- patients registered there; null: all branches
    reason         text NOT NULL CHECK (length(reason) BETWEEN 10 AND 300),
    created_at     timestamptz NOT NULL,
    created_by     text NOT NULL,
    created_name   text NOT NULL,
    expires_at     timestamptz NOT NULL,
    alert_phone    text NOT NULL CHECK (alert_phone ~ '^\+91[6-9][0-9]{9}$'),
    downloaded_at  timestamptz,
    row_count      int CHECK (row_count >= 0),
    file_sha256    text CHECK (file_sha256 ~ '^[0-9a-f]{64}$'),
    CHECK (expires_at > created_at AND expires_at <= created_at + interval '15 minutes'),
    CHECK ((downloaded_at IS NULL) = (row_count IS NULL) AND (row_count IS NULL) = (file_sha256 IS NULL))
);
CREATE INDEX data_export_tenant_created ON data_export (tenant_id, created_at DESC);
ALTER TABLE data_export ENABLE ROW LEVEL SECURITY;
ALTER TABLE data_export FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON data_export USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON data_export TO amracare_app;
GRANT UPDATE (downloaded_at, row_count, file_sha256) ON data_export TO amracare_app;
