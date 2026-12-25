-- DEV-051 (handbook 9ak): admissions, bed assignments and transfers.
-- An admission is one in-patient stay at a branch, with its IP number. A bed assignment is the time a patient spends
-- in one bed: a transfer ends one and starts the next at the same minute (EC-33), so bed charges (DEV-056) can be split
-- by the bed class of each. A bed can have only one open assignment and a patient only one open admission (EC-32).

CREATE TABLE admission (
    id                     uuid PRIMARY KEY,
    tenant_id              uuid NOT NULL REFERENCES tenant(id),
    facility_id            uuid NOT NULL REFERENCES facility(id),
    patient_id             uuid NOT NULL REFERENCES patient(id),
    number                 text NOT NULL,
    doctor_id              uuid NOT NULL REFERENCES doctor(id),
    reason                 text NOT NULL CHECK (length(reason) BETWEEN 3 AND 500),
    admitted_at            timestamptz NOT NULL,
    admitted_by            text NOT NULL,
    expected_discharge_on  date,
    status                 text NOT NULL DEFAULT 'ADMITTED' CHECK (status IN ('ADMITTED', 'DISCHARGED')),
    discharged_at          timestamptz,
    version                int NOT NULL DEFAULT 1,
    UNIQUE (tenant_id, facility_id, number),
    CHECK ((status = 'DISCHARGED') = (discharged_at IS NOT NULL)),
    CHECK (discharged_at IS NULL OR discharged_at >= admitted_at)
);
CREATE UNIQUE INDEX admission_one_open_per_patient ON admission (patient_id) WHERE status = 'ADMITTED';
CREATE INDEX admission_tenant ON admission (tenant_id, facility_id, status, admitted_at DESC);
ALTER TABLE admission ENABLE ROW LEVEL SECURITY;
ALTER TABLE admission FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON admission USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON admission TO amracare_app;
GRANT UPDATE (doctor_id, expected_discharge_on, status, discharged_at, version) ON admission TO amracare_app;

CREATE TABLE bed_assignment (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    admission_id  uuid NOT NULL REFERENCES admission(id),
    bed_id        uuid NOT NULL REFERENCES bed(id),
    started_at    timestamptz NOT NULL,
    started_by    text NOT NULL,
    ended_at      timestamptz,
    ended_by      text,
    end_reason    text CHECK (end_reason IN ('TRANSFER', 'DISCHARGE')),
    note          text CHECK (length(note) BETWEEN 1 AND 300),
    CHECK ((ended_at IS NULL) = (end_reason IS NULL) AND (ended_at IS NULL) = (ended_by IS NULL)),
    CHECK (ended_at IS NULL OR ended_at >= started_at),
    CHECK (date_trunc('minute', started_at) = started_at AND (ended_at IS NULL OR date_trunc('minute', ended_at) = ended_at))
);
-- EC-32: one patient per bed at a time; one bed per patient at a time
CREATE UNIQUE INDEX bed_assignment_open_bed ON bed_assignment (bed_id) WHERE ended_at IS NULL;
CREATE UNIQUE INDEX bed_assignment_open_admission ON bed_assignment (admission_id) WHERE ended_at IS NULL;
CREATE INDEX bed_assignment_admission ON bed_assignment (tenant_id, admission_id, started_at);
ALTER TABLE bed_assignment ENABLE ROW LEVEL SECURITY;
ALTER TABLE bed_assignment FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON bed_assignment USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON bed_assignment TO amracare_app;
GRANT UPDATE (ended_at, ended_by, end_reason) ON bed_assignment TO amracare_app;
