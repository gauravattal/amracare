-- DEV-095 (handbook 9bk): teleconsultations by the Telemedicine Practice Guidelines (Board of Governors in
-- supersession of MCI, March 2020): who the doctor is (registration), how the patient was identified, consent
-- (implied when the patient starts, recorded when the doctor starts), the mode, first consult or follow-up, and a
-- record of the call. Insert-only: the start, and the end with the record; kept like other medical records.

CREATE TABLE teleconsult (
    id                    uuid PRIMARY KEY,
    tenant_id             uuid NOT NULL REFERENCES tenant(id),
    facility_id           uuid NOT NULL REFERENCES facility(id),
    patient_id            uuid NOT NULL REFERENCES patient(id),
    doctor_id             uuid NOT NULL REFERENCES doctor(id),
    doctor_name           text NOT NULL,
    doctor_registration   text NOT NULL CHECK (length(doctor_registration) BETWEEN 3 AND 60),
    mode                  text NOT NULL CHECK (mode IN ('VIDEO', 'AUDIO', 'TEXT')),
    initiated_by          text NOT NULL CHECK (initiated_by IN ('PATIENT', 'DOCTOR', 'CAREGIVER', 'HEALTH_WORKER')),
    first_consult         boolean NOT NULL,
    identity_method       text NOT NULL CHECK (identity_method IN ('KNOWN_PATIENT', 'NAME_AGE_ADDRESS', 'PHOTO_ID', 'CAREGIVER_VOUCHES')),
    identity_note         text CHECK (length(identity_note) <= 200),
    consent               text NOT NULL CHECK (consent IN ('IMPLIED', 'EXPLICIT')),
    consent_note          text CHECK (length(consent_note) <= 200),
    caregiver_name        text CHECK (length(caregiver_name) <= 120),
    started_at            timestamptz NOT NULL,
    started_by            text NOT NULL,
    CHECK (initiated_by = 'PATIENT' OR consent = 'EXPLICIT'),
    CHECK (initiated_by NOT IN ('CAREGIVER') OR caregiver_name IS NOT NULL),
    CHECK (identity_method <> 'CAREGIVER_VOUCHES' OR caregiver_name IS NOT NULL)
);
CREATE INDEX teleconsult_branch ON teleconsult (facility_id, started_at DESC);
CREATE INDEX teleconsult_patient ON teleconsult (patient_id, started_at DESC);
ALTER TABLE teleconsult ENABLE ROW LEVEL SECURITY;
ALTER TABLE teleconsult FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON teleconsult USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON teleconsult TO amracare_app;

CREATE TABLE teleconsult_end (
    teleconsult_id   uuid PRIMARY KEY REFERENCES teleconsult(id),
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    ended_at         timestamptz NOT NULL,
    complaint        text CHECK (length(complaint) <= 2000),
    findings         text CHECK (length(findings) <= 2000),
    advice           text NOT NULL CHECK (length(advice) BETWEEN 2 AND 4000),
    outcome          text NOT NULL CHECK (outcome IN ('ADVICE_GIVEN', 'SEE_IN_PERSON', 'EMERGENCY_REFERRED', 'CALL_FAILED')),
    follow_up        text CHECK (length(follow_up) <= 200),
    ended_by         text NOT NULL
);
ALTER TABLE teleconsult_end ENABLE ROW LEVEL SECURITY;
ALTER TABLE teleconsult_end FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON teleconsult_end USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON teleconsult_end TO amracare_app;
