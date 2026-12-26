-- DEV-059 (handbook 9as): the discharge summary and discharge types (EC-34).
-- The doctor writes the discharge summary as versions (drafts, then one signed version, never changed). Signing
-- discharges the patient: the stay's type is NORMAL, DAMA (against medical advice), ABSCONDED or DEATH, each with
-- its own printed documents. A death marks the patient deceased: every message for them stops (the notification
-- status skipped_deceased), their future appointments are cancelled and the family's links stopped.

CREATE TABLE discharge_summary_version (
    id               uuid PRIMARY KEY,
    tenant_id        uuid NOT NULL REFERENCES tenant(id),
    facility_id      uuid NOT NULL REFERENCES facility(id),
    admission_id     uuid NOT NULL REFERENCES admission(id),
    patient_id       uuid NOT NULL REFERENCES patient(id),
    seq              int NOT NULL CHECK (seq >= 1),
    discharge_type   text NOT NULL CHECK (discharge_type IN ('NORMAL', 'DAMA', 'ABSCONDED', 'DEATH')),
    body             jsonb NOT NULL CHECK (jsonb_typeof(body) = 'object'),
    discharged_at    timestamptz,                        -- the time of discharge, leaving, noticing absence or death
    signed           boolean NOT NULL DEFAULT false,
    template_version int,                                -- the layout its documents print with (set when signed)
    written_at       timestamptz NOT NULL,
    written_by       text NOT NULL,
    written_name     text NOT NULL,
    UNIQUE (admission_id, seq),
    CHECK (NOT signed OR (discharged_at IS NOT NULL AND template_version IS NOT NULL))
);
CREATE UNIQUE INDEX discharge_summary_signed_once ON discharge_summary_version (admission_id) WHERE signed;
ALTER TABLE discharge_summary_version ENABLE ROW LEVEL SECURITY;
ALTER TABLE discharge_summary_version FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON discharge_summary_version USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON discharge_summary_version TO amracare_app;          -- insert-only, like signed notes (9m)

-- the stay's type once discharged (none were discharged before this migration)
ALTER TABLE admission ADD COLUMN discharge_type text CHECK (discharge_type IN ('NORMAL', 'DAMA', 'ABSCONDED', 'DEATH'));
ALTER TABLE admission ADD CONSTRAINT admission_discharge_type CHECK ((status = 'DISCHARGED') = (discharge_type IS NOT NULL));
GRANT UPDATE (discharge_type) ON admission TO amracare_app;

-- a death recorded at this hospital
ALTER TABLE patient ADD COLUMN deceased_at timestamptz;
ALTER TABLE patient ADD COLUMN deceased_admission_id uuid REFERENCES admission(id);
ALTER TABLE patient ADD CONSTRAINT patient_deceased CHECK (deceased_admission_id IS NULL OR deceased_at IS NOT NULL);

ALTER TABLE notification_message DROP CONSTRAINT notification_message_status_check;
ALTER TABLE notification_message ADD CONSTRAINT notification_message_status_check
    CHECK (status IN ('queued', 'sent', 'delivered', 'read', 'failed', 'skipped_opt_out', 'skipped_throttled', 'skipped_no_app', 'skipped_deceased'));
