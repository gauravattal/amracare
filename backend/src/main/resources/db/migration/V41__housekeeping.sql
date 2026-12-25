-- DEV-052 (handbook 9al): housekeeping tasks. When a patient leaves a bed (transfer now, discharge in DEV-059) the bed
-- goes to CLEANING and a task opens; marking the task done makes the bed FREE (EC-35). One open task per bed.

CREATE TABLE housekeeping_task (
    id            uuid PRIMARY KEY,
    tenant_id     uuid NOT NULL REFERENCES tenant(id),
    facility_id   uuid NOT NULL REFERENCES facility(id),
    bed_id        uuid NOT NULL REFERENCES bed(id),
    reason        text NOT NULL CHECK (reason IN ('TRANSFER', 'DISCHARGE')),
    requested_at  timestamptz NOT NULL,
    requested_by  text NOT NULL,
    done_at       timestamptz,
    done_by       text,
    CHECK ((done_at IS NULL) = (done_by IS NULL)),
    CHECK (done_at IS NULL OR done_at >= requested_at)
);
CREATE UNIQUE INDEX housekeeping_task_open_bed ON housekeeping_task (bed_id) WHERE done_at IS NULL;
CREATE INDEX housekeeping_task_branch ON housekeeping_task (tenant_id, facility_id, requested_at DESC);
ALTER TABLE housekeeping_task ENABLE ROW LEVEL SECURITY;
ALTER TABLE housekeeping_task FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON housekeeping_task USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT ON housekeeping_task TO amracare_app;
GRANT UPDATE (done_at, done_by) ON housekeeping_task TO amracare_app;
