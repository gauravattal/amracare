-- DEV-077 (handbook 9bb): the duty roster and shift swaps (EC-51).
--
-- A branch keeps its shifts (code, start and end time, break). A duty is one staff member on one shift on a day; the
-- day is the day the shift starts, even when it ends after midnight (EC-51), and the duty keeps its own start and end
-- times, so changing a shift later does not move duties already planned. A person never has two duties that overlap.
-- A swap is asked by the person on the duty, accepted by the colleague, and approved by someone who plans the roster
-- (not one of the two); approving cancels the duties involved and writes the new ones in the same transaction.

CREATE TABLE shift_template (
    id             uuid PRIMARY KEY,
    tenant_id      uuid NOT NULL REFERENCES tenant(id),
    facility_id    uuid NOT NULL REFERENCES facility(id),
    code           text NOT NULL CHECK (code ~ '^[A-Z0-9]{1,4}$'),
    name           text NOT NULL CHECK (length(name) BETWEEN 2 AND 60),
    starts_at      time NOT NULL,
    ends_at        time NOT NULL,                     -- at or before starts_at: the shift ends the next day
    break_minutes  int NOT NULL DEFAULT 0 CHECK (break_minutes BETWEEN 0 AND 240),
    active         boolean NOT NULL DEFAULT true,
    version        int NOT NULL DEFAULT 1,
    created_at     timestamptz NOT NULL,
    created_by     text NOT NULL,
    updated_at     timestamptz,
    updated_by     text,
    UNIQUE (facility_id, code)
);

CREATE TABLE roster_entry (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    staff_id        uuid NOT NULL REFERENCES staff_member(id),
    duty_date       date NOT NULL,                     -- the day the shift starts (EC-51)
    shift_id        uuid NOT NULL REFERENCES shift_template(id),
    starts_at       timestamptz NOT NULL,
    ends_at         timestamptz NOT NULL,
    break_minutes   int NOT NULL CHECK (break_minutes BETWEEN 0 AND 240),
    unit            text CHECK (length(unit) BETWEEN 1 AND 60),   -- a ward or desk, if the branch uses them
    note            text CHECK (length(note) <= 200),
    source          text NOT NULL CHECK (source IN ('PLAN', 'SWAP')),
    swap_id         uuid,
    status          text NOT NULL CHECK (status IN ('ON', 'CANCELLED')),
    created_at      timestamptz NOT NULL,
    created_by      text NOT NULL,
    created_name    text NOT NULL,
    cancelled_at    timestamptz,
    cancelled_by    text,
    cancel_reason   text CHECK (length(cancel_reason) BETWEEN 2 AND 200),
    CHECK (ends_at > starts_at AND ends_at - starts_at <= interval '24 hours'),
    CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL)),
    CHECK ((source = 'SWAP') = (swap_id IS NOT NULL))
);
CREATE INDEX roster_entry_day ON roster_entry (tenant_id, facility_id, duty_date) WHERE status = 'ON';
CREATE INDEX roster_entry_staff ON roster_entry (staff_id, starts_at) WHERE status = 'ON';

CREATE TABLE shift_swap (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    from_entry_id   uuid NOT NULL REFERENCES roster_entry(id),
    from_staff_id   uuid NOT NULL REFERENCES staff_member(id),
    to_staff_id     uuid NOT NULL REFERENCES staff_member(id),
    to_entry_id     uuid REFERENCES roster_entry(id),   -- NULL: the colleague takes the duty; else the two exchange duties
    reason          text NOT NULL CHECK (length(reason) BETWEEN 2 AND 200),
    status          text NOT NULL CHECK (status IN ('ASKED', 'ACCEPTED', 'DECLINED', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    asked_at        timestamptz NOT NULL,
    asked_by        text NOT NULL,
    answered_at     timestamptz,
    answered_by     text,
    decided_at      timestamptz,
    decided_by      text,
    decided_name    text,
    decision_note   text CHECK (length(decision_note) <= 200),
    CHECK (from_staff_id <> to_staff_id),
    CHECK (decided_by IS NULL OR (decided_by <> asked_by AND decided_by IS DISTINCT FROM answered_by))
);
CREATE UNIQUE INDEX shift_swap_one_open ON shift_swap (from_entry_id) WHERE status IN ('ASKED', 'ACCEPTED');
ALTER TABLE roster_entry ADD CONSTRAINT roster_entry_swap_fk FOREIGN KEY (swap_id) REFERENCES shift_swap(id);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['shift_template', 'roster_entry', 'shift_swap'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO amracare_app', t);
    END LOOP;
END $$;
GRANT UPDATE (name, starts_at, ends_at, break_minutes, active, version, updated_at, updated_by) ON shift_template TO amracare_app;
GRANT UPDATE (status, cancelled_at, cancelled_by, cancel_reason) ON roster_entry TO amracare_app;
GRANT UPDATE (status, answered_at, answered_by, decided_at, decided_by, decided_name, decision_note) ON shift_swap TO amracare_app;
