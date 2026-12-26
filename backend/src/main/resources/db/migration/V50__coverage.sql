-- DEV-070 (handbook 9av): payers' plans and a patient's coverage. A plan belongs to a payer (an insurer's policy
-- product, a scheme such as MJPJAY, a company's staff cover) and may carry a room-rent limit and a co-pay share for the
-- desk to see. A patient's coverage names the payer, the plan if known, the member or policy number, whose cover it is
-- and the dates it is valid. Coverage is never edited: a wrong or lapsed one is ended (with a reason) and a new one
-- added. A pre-authorisation may start from a coverage.

CREATE TABLE payer_plan (
    id                     uuid PRIMARY KEY,
    tenant_id              uuid NOT NULL REFERENCES tenant(id),
    payer_id               uuid NOT NULL REFERENCES payer(id),
    name                   text NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
    room_rent_limit_paise  bigint CHECK (room_rent_limit_paise > 0 AND room_rent_limit_paise % 100 = 0),   -- per day, whole rupees
    copay_percent          int CHECK (copay_percent BETWEEN 0 AND 100),
    active                 boolean NOT NULL DEFAULT true,
    created_at             timestamptz NOT NULL,
    created_by             text NOT NULL
);
CREATE UNIQUE INDEX payer_plan_name ON payer_plan (payer_id, lower(name));
ALTER TABLE payer_plan ENABLE ROW LEVEL SECURITY;
ALTER TABLE payer_plan FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payer_plan USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON payer_plan TO amracare_app;
GRANT UPDATE (active, room_rent_limit_paise, copay_percent) ON payer_plan TO amracare_app;

CREATE TABLE patient_coverage (
    id                 uuid PRIMARY KEY,
    tenant_id          uuid NOT NULL REFERENCES tenant(id),
    patient_id         uuid NOT NULL REFERENCES patient(id),
    payer_id           uuid NOT NULL REFERENCES payer(id),
    plan_id            uuid REFERENCES payer_plan(id),
    member_number      text NOT NULL CHECK (length(member_number) BETWEEN 1 AND 40),
    relation           text NOT NULL CHECK (relation IN ('SELF', 'SPOUSE', 'CHILD', 'PARENT', 'OTHER')),
    holder_name        text CHECK (length(holder_name) BETWEEN 2 AND 120),       -- whose cover, when not the patient's own
    valid_from         date,
    valid_to           date,
    sum_insured_paise  bigint CHECK (sum_insured_paise > 0 AND sum_insured_paise % 100 = 0),
    created_at         timestamptz NOT NULL,
    created_by         text NOT NULL,
    created_name       text NOT NULL,
    ended_at           timestamptz,
    ended_by           text,
    ended_name         text,
    ended_reason       text CHECK (length(ended_reason) BETWEEN 3 AND 200),
    CHECK (valid_to IS NULL OR valid_from IS NULL OR valid_to >= valid_from),
    CHECK ((relation = 'SELF') = (holder_name IS NULL)),
    CHECK ((ended_at IS NULL) = (ended_by IS NULL) AND (ended_at IS NULL) = (ended_reason IS NULL) AND (ended_at IS NULL) = (ended_name IS NULL))
);
CREATE INDEX patient_coverage_patient ON patient_coverage (patient_id);
-- the same card twice on one patient only once it was ended
CREATE UNIQUE INDEX patient_coverage_once ON patient_coverage (patient_id, payer_id, lower(member_number)) WHERE ended_at IS NULL;
ALTER TABLE patient_coverage ENABLE ROW LEVEL SECURITY;
ALTER TABLE patient_coverage FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON patient_coverage USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON patient_coverage TO amracare_app;
GRANT UPDATE (ended_at, ended_by, ended_name, ended_reason) ON patient_coverage TO amracare_app;

-- an ended coverage stays ended (never reopened or re-dated)
CREATE FUNCTION patient_coverage_stays_ended() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.ended_at IS NOT NULL THEN
        RAISE EXCEPTION 'patient_coverage % is ended and cannot change', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER patient_coverage_stays_ended BEFORE UPDATE ON patient_coverage FOR EACH ROW EXECUTE FUNCTION patient_coverage_stays_ended();

ALTER TABLE preauth ADD COLUMN coverage_id uuid REFERENCES patient_coverage(id);
