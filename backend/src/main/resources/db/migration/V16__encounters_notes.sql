-- DEV-030: OPD encounters (visits) and versioned clinical notes. Handbook 9m.
-- Notes are never changed: every save (draft, signature, amendment) adds a version, and the app role has no UPDATE
-- or DELETE on either table, so a signed note cannot be altered by any code path.

CREATE TABLE encounter (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    patient_id       uuid NOT NULL REFERENCES patient(id),
    queue_token_id   uuid UNIQUE REFERENCES queue_token(id),   -- one encounter per OPD token
    session_key      text,
    doctor_name      text NOT NULL,                             -- the session's doctor, for the record
    kind             text NOT NULL DEFAULT 'OPD' CHECK (kind IN ('OPD')),
    care_started_at  timestamptz NOT NULL,                      -- EC-21: when care was given (shown with the signing time)
    started_by       text NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX encounter_patient ON encounter (tenant_id, patient_id, care_started_at DESC);
CREATE INDEX encounter_facility ON encounter (tenant_id, facility_id, care_started_at DESC);

CREATE TABLE clinical_note_version (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    encounter_id     uuid NOT NULL REFERENCES encounter(id),
    version          int  NOT NULL CHECK (version >= 1),
    status           text NOT NULL CHECK (status IN ('DRAFT', 'SIGNED')),
    chief_complaint  text CHECK (length(chief_complaint) <= 4000),
    history          text CHECK (length(history) <= 4000),
    examination      text CHECK (length(examination) <= 4000),
    diagnosis        text CHECK (length(diagnosis) <= 4000),
    plan             text CHECK (length(plan) <= 4000),
    follow_up        text CHECK (length(follow_up) <= 4000),
    written_at       timestamptz NOT NULL,                      -- for SIGNED: the signing time
    written_by       text NOT NULL,
    written_by_name  text NOT NULL,
    reason           text CHECK (length(reason) <= 500),        -- why it changed after signing or after 24 hours
    UNIQUE (encounter_id, version),
    CONSTRAINT note_has_text CHECK (num_nonnulls(chief_complaint, history, examination, diagnosis, plan, follow_up) > 0)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['encounter', 'clinical_note_version'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);   -- no UPDATE, no DELETE: history only grows
    END LOOP;
END $$;
