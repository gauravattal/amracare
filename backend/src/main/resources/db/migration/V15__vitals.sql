-- DEV-029: triage vitals. Handbook 9l. A reading is never changed or deleted: a wrong one is marked "entered in error"
-- with a reason and a new one is recorded. The levels (normal, low, high, critical) are worked out when it is recorded
-- and stored with it, so the record shows what the doctor saw even if the ranges change later.

CREATE TABLE vitals (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    facility_id        uuid NOT NULL REFERENCES facility(id),
    patient_id         uuid NOT NULL REFERENCES patient(id),
    queue_token_id     uuid REFERENCES queue_token(id),            -- the OPD visit, when taken at triage
    session_key        text,
    recorded_at        timestamptz NOT NULL,
    recorded_by        text NOT NULL,
    temperature_c      numeric(3, 1) CHECK (temperature_c BETWEEN 30.0 AND 45.0),
    pulse              int CHECK (pulse BETWEEN 20 AND 250),
    respiratory_rate   int CHECK (respiratory_rate BETWEEN 4 AND 100),
    systolic           int CHECK (systolic BETWEEN 40 AND 300),
    diastolic          int CHECK (diastolic BETWEEN 20 AND 200),
    spo2               int CHECK (spo2 BETWEEN 50 AND 100),
    weight_kg          numeric(5, 2) CHECK (weight_kg BETWEEN 0.30 AND 350.00),
    height_cm          numeric(4, 1) CHECK (height_cm BETWEEN 20.0 AND 250.0),
    glucose_mg_dl      int CHECK (glucose_mg_dl BETWEEN 10 AND 1000),
    glucose_fasting    boolean,
    pain_score         int CHECK (pain_score BETWEEN 0 AND 10),
    note               text CHECK (length(note) <= 500),
    age_months         int,                                         -- age when taken (ranges depend on it)
    age_estimated      boolean NOT NULL DEFAULT false,
    assessment         jsonb NOT NULL,                              -- [{measure, value, level, usual}] at recording
    worst_level        text NOT NULL CHECK (worst_level IN ('NORMAL', 'LOW', 'HIGH', 'CRITICAL_LOW', 'CRITICAL_HIGH')),
    voided_at          timestamptz,
    voided_by          text,
    void_reason        text,
    CONSTRAINT vitals_something CHECK (num_nonnulls(temperature_c, pulse, respiratory_rate, systolic, diastolic, spo2,
                                                    weight_kg, height_cm, glucose_mg_dl, pain_score) > 0),
    CONSTRAINT vitals_bp_pair CHECK ((systolic IS NULL) = (diastolic IS NULL) AND (systolic IS NULL OR systolic > diastolic)),
    CONSTRAINT vitals_void CHECK ((voided_at IS NULL) = (void_reason IS NULL))
);
CREATE INDEX vitals_patient ON vitals (tenant_id, patient_id, recorded_at DESC);
CREATE INDEX vitals_session ON vitals (tenant_id, session_key) WHERE session_key IS NOT NULL;

ALTER TABLE vitals ENABLE ROW LEVEL SECURITY;
ALTER TABLE vitals FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON vitals USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON vitals TO amracare_app;
GRANT UPDATE (voided_at, voided_by, void_reason) ON vitals TO amracare_app;   -- nothing else of a reading can change
