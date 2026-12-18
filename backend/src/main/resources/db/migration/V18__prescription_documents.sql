-- DEV-032: prescription PDFs (one per signed version and language) and the secret links sent to patients. Handbook 9o.
-- Insert-only for the app role. A link's code is never stored, only its SHA-256; the public link endpoint sets
-- app.rx_code to that hash, which shows that one link and its document, and nothing else.

CREATE TABLE prescription_document (
    id                uuid PRIMARY KEY,
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    prescription_id   uuid NOT NULL REFERENCES prescription(id),
    version           int  NOT NULL CHECK (version >= 1),
    language          text NOT NULL CHECK (language IN ('en', 'mr', 'hi')),
    template          text NOT NULL,
    template_version  int  NOT NULL,
    sha256            text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    pdf               bytea NOT NULL CHECK (length(pdf) BETWEEN 1 AND 5242880),
    created_at        timestamptz NOT NULL,
    created_by        text NOT NULL,
    UNIQUE (prescription_id, version, language)
);

CREATE TABLE prescription_link (
    id           uuid PRIMARY KEY,
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    document_id  uuid NOT NULL REFERENCES prescription_document(id),
    code_hash    text NOT NULL UNIQUE CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    expires_at   timestamptz NOT NULL,
    message_id   uuid,                       -- the notification_message that carried it
    created_at   timestamptz NOT NULL,
    created_by   text NOT NULL               -- 'system' for the automatic send after signing
);
CREATE INDEX prescription_link_document ON prescription_link (document_id);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['prescription_document', 'prescription_link'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;

CREATE POLICY link_by_code ON prescription_link FOR SELECT
    USING (code_hash = nullif(current_setting('app.rx_code', true), ''));
CREATE POLICY document_by_link ON prescription_document FOR SELECT
    USING (EXISTS (SELECT 1 FROM prescription_link l
                    WHERE l.document_id = prescription_document.id
                      AND l.code_hash = nullif(current_setting('app.rx_code', true), '')));
