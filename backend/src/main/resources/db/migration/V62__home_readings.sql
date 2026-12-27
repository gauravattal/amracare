-- DEV-092 (handbook 9bi): blood pressure and sugar the patient measures at home, entered in the app, for the doctor
-- to see as a trend in the consultation. Insert-only; a reading entered by mistake is removed by a second row.

CREATE TABLE home_reading (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    patient_id      uuid NOT NULL REFERENCES patient(id),
    kind            text NOT NULL CHECK (kind IN ('BP', 'SUGAR')),
    systolic        int CHECK (systolic BETWEEN 60 AND 260),
    diastolic       int CHECK (diastolic BETWEEN 30 AND 160),
    pulse           int CHECK (pulse BETWEEN 30 AND 220),
    glucose_mg_dl   int CHECK (glucose_mg_dl BETWEEN 20 AND 600),
    glucose_when    text CHECK (glucose_when IN ('FASTING', 'AFTER_MEAL', 'RANDOM')),
    measured_at     timestamptz NOT NULL,
    note            text CHECK (length(note) <= 200),
    entered_at      timestamptz NOT NULL,
    entered_by      text NOT NULL,
    CHECK (kind <> 'BP' OR (systolic IS NOT NULL AND diastolic IS NOT NULL AND systolic > diastolic AND glucose_mg_dl IS NULL)),
    CHECK (kind <> 'SUGAR' OR (glucose_mg_dl IS NOT NULL AND glucose_when IS NOT NULL AND systolic IS NULL AND diastolic IS NULL))
);
CREATE INDEX home_reading_patient ON home_reading (patient_id, measured_at DESC);
ALTER TABLE home_reading ENABLE ROW LEVEL SECURITY;
ALTER TABLE home_reading FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON home_reading USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON home_reading TO amracare_app;

CREATE TABLE home_reading_removed (
    reading_id   uuid PRIMARY KEY REFERENCES home_reading(id),
    tenant_id    uuid NOT NULL REFERENCES tenant(id),
    removed_at   timestamptz NOT NULL,
    removed_by   text NOT NULL
);
ALTER TABLE home_reading_removed ENABLE ROW LEVEL SECURITY;
ALTER TABLE home_reading_removed FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON home_reading_removed USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON home_reading_removed TO amracare_app;
