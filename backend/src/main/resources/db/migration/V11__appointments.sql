-- DEV-026: appointments and the waitlist. Handbook section 9i.
-- An appointment is a patient in one slot of one OPD session (session_key from SessionCalendar). It is never
-- deleted: "delete" at the desk cancels it with a reason and hides it from the lists; the row stays as history.

CREATE TABLE appointment (
    id              uuid PRIMARY KEY,
    tenant_id       uuid NOT NULL REFERENCES tenant(id),
    facility_id     uuid NOT NULL REFERENCES facility(id),
    doctor_id       uuid NOT NULL REFERENCES doctor(id),
    patient_id      uuid NOT NULL REFERENCES patient(id),
    session_key     text NOT NULL,
    session_date    date NOT NULL,                         -- the day the session starts (EC-16)
    slot_start      timestamp NOT NULL,                    -- India's local time
    slot_minutes    int  NOT NULL CHECK (slot_minutes BETWEEN 3 AND 120),
    source          text NOT NULL CHECK (source IN ('DESK', 'PHONE', 'WAITLIST', 'DOCTOR')),
    status          text NOT NULL DEFAULT 'BOOKED' CHECK (status IN ('BOOKED', 'ARRIVED', 'CANCELLED')),
    note            text,
    booked_at       timestamptz NOT NULL,
    booked_by       text NOT NULL,
    arrived_at      timestamptz,
    arrived_on_time boolean,                               -- EC-14: within the grace minutes of the slot
    cancelled_at    timestamptz,
    cancelled_by    text,
    cancel_reason   text,
    version         int NOT NULL DEFAULT 0,
    CONSTRAINT appointment_arrival CHECK ((status = 'ARRIVED') = (arrived_at IS NOT NULL) OR status = 'CANCELLED'),
    CONSTRAINT appointment_cancel CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL AND cancel_reason IS NOT NULL))
);
-- One patient per slot, and one appointment per patient per session, among appointments not cancelled. These make
-- two receptionists booking the same slot at the same moment safe: the second gets "slot-taken".
CREATE UNIQUE INDEX appointment_one_per_slot ON appointment (doctor_id, slot_start) WHERE status <> 'CANCELLED';
CREATE UNIQUE INDEX appointment_one_per_session ON appointment (patient_id, session_key) WHERE status <> 'CANCELLED';
CREATE INDEX appointment_session ON appointment (tenant_id, session_key);
CREATE INDEX appointment_patient ON appointment (tenant_id, patient_id, session_date);
CREATE INDEX appointment_day ON appointment (tenant_id, facility_id, session_date);

-- The waitlist of a full session (EC-15). When a slot frees, the first WAITING entry gets an OFFER for that slot,
-- held for a few minutes (offer_expires_at); then the next. Only one offer per slot at a time.
CREATE TABLE waitlist_entry (
    id                uuid PRIMARY KEY,
    tenant_id         uuid NOT NULL REFERENCES tenant(id),
    facility_id       uuid NOT NULL REFERENCES facility(id),
    doctor_id         uuid NOT NULL REFERENCES doctor(id),
    patient_id        uuid NOT NULL REFERENCES patient(id),
    session_key       text NOT NULL,
    session_date      date NOT NULL,
    status            text NOT NULL DEFAULT 'WAITING'
                      CHECK (status IN ('WAITING', 'OFFERED', 'BOOKED', 'DECLINED', 'EXPIRED', 'REMOVED')),
    note              text,
    created_at        timestamptz NOT NULL,
    created_by        text NOT NULL,
    offer_slot_start  timestamp,
    offered_at        timestamptz,
    offer_expires_at  timestamptz,
    resolved_at       timestamptz,
    resolved_by       text,
    resolve_reason    text,
    appointment_id    uuid REFERENCES appointment(id),
    version           int NOT NULL DEFAULT 0,
    CONSTRAINT waitlist_offer CHECK ((status = 'OFFERED') = (offer_expires_at IS NOT NULL AND offered_at IS NOT NULL AND offer_slot_start IS NOT NULL)
                                     OR status IN ('BOOKED', 'DECLINED', 'EXPIRED', 'REMOVED'))
);
CREATE UNIQUE INDEX waitlist_one_per_session ON waitlist_entry (patient_id, session_key) WHERE status IN ('WAITING', 'OFFERED');
CREATE UNIQUE INDEX waitlist_one_offer_per_slot ON waitlist_entry (session_key, offer_slot_start) WHERE status = 'OFFERED';
CREATE INDEX waitlist_session ON waitlist_entry (tenant_id, session_key, created_at);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['appointment', 'waitlist_entry'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
        EXECUTE format('GRANT SELECT, INSERT, UPDATE ON %I TO amracare_app', t);   -- no DELETE
    END LOOP;
END $$;

-- When open offers run out. Holds only ids and a time, no patient data, and is not tenant-scoped, so the minute job
-- (OfferTimer) can find due offers in every hospital; it then works inside that hospital's scope.
CREATE TABLE waitlist_offer_timer (
    entry_id    uuid PRIMARY KEY,
    tenant_id   uuid NOT NULL,
    expires_at  timestamptz NOT NULL,
    done        boolean NOT NULL DEFAULT false
);
CREATE INDEX waitlist_offer_timer_due ON waitlist_offer_timer (expires_at) WHERE NOT done;
GRANT SELECT, INSERT, UPDATE ON waitlist_offer_timer TO amracare_app;
