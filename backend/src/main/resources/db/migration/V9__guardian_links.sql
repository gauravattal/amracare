-- DEV-023: guardian and family links (EC-07), patients who cannot decide for themselves, and patient-app access
-- limited to linked people. Handbook section 9g.

-- A patient who cannot make decisions (unconscious for a long time, advanced dementia, severe intellectual
-- disability…). Like a child, such a patient is reached through a guardian.
ALTER TABLE patient
    ADD COLUMN lacks_capacity boolean NOT NULL DEFAULT false,
    ADD COLUMN capacity_note  text;

-- One person related to a patient. The person is another patient record (related_patient_id) or just a name and
-- mobile number. Read it as: "<name> is the patient's <relation>". guardian = may decide and consent for the patient
-- and see the patient's records in the app, which only counts while the patient needs a guardian (a child or
-- lacks_capacity). Links are ended, never deleted.
CREATE TABLE patient_link (
    id                  uuid PRIMARY KEY,
    tenant_id           uuid NOT NULL REFERENCES tenant(id),
    patient_id          uuid NOT NULL REFERENCES patient(id),
    related_patient_id  uuid REFERENCES patient(id),
    name                text NOT NULL,
    phone               text,
    relation            text NOT NULL CHECK (relation IN ('MOTHER', 'FATHER', 'PARENT', 'SPOUSE', 'CHILD', 'SIBLING',
                            'GRANDPARENT', 'GRANDCHILD', 'LEGAL_GUARDIAN', 'CAREGIVER', 'RELATIVE', 'OTHER')),
    guardian            boolean NOT NULL DEFAULT false,
    -- Consent of the guardian (DPDP Act section 9, Rules 10 and 11): how it was given, that staff checked an
    -- identity document showing an adult, when, and by whom.
    consent_method      text CHECK (consent_method IN ('SIGNED_FORM', 'VERBAL_WITNESSED')),
    identity_checked    boolean NOT NULL DEFAULT false,
    consent_at          timestamptz,
    consent_by          text,
    note                text,
    created_at          timestamptz NOT NULL DEFAULT now(),
    created_by          text NOT NULL,
    ended_at            timestamptz,
    ended_by            text,
    end_reason          text,
    version             int NOT NULL DEFAULT 0,
    CONSTRAINT patient_link_not_to_itself CHECK (related_patient_id IS NULL OR related_patient_id <> patient_id),
    CONSTRAINT patient_link_consent_complete CHECK (consent_method IS NULL OR (consent_at IS NOT NULL AND consent_by IS NOT NULL)),
    CONSTRAINT patient_link_end_complete CHECK (ended_at IS NULL OR (ended_by IS NOT NULL AND end_reason IS NOT NULL))
);
CREATE INDEX patient_link_patient ON patient_link (tenant_id, patient_id);
CREATE INDEX patient_link_related ON patient_link (tenant_id, related_patient_id) WHERE related_patient_id IS NOT NULL;
CREATE INDEX patient_link_phone ON patient_link (phone) WHERE phone IS NOT NULL AND guardian AND ended_at IS NULL;
-- The same two records are linked once at a time.
CREATE UNIQUE INDEX patient_link_one_active ON patient_link (patient_id, related_patient_id)
    WHERE related_patient_id IS NOT NULL AND ended_at IS NULL;

ALTER TABLE patient_link ENABLE ROW LEVEL SECURITY;
ALTER TABLE patient_link FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON patient_link
    USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
GRANT SELECT, INSERT, UPDATE ON patient_link TO amracare_app;   -- no DELETE: links are ended

-- Patient-app access (EC-01, EC-07). V8 let a verified phone read every record carrying it. Now:
--  * a record carrying the phone, only if that patient decides for themselves (adult, has capacity);
--  * a record that needs a guardian, only through an active guardian link with that phone and recorded consent.
-- As in V8 these are read-only, and the app's code (PatientRecords) applies the same rules.
DROP POLICY patient_by_verified_phone ON patient;
CREATE POLICY patient_by_verified_phone ON patient FOR SELECT
    USING (phone IS NOT NULL AND phone = nullif(current_setting('app.patient_phone', true), '')
           AND NOT lacks_capacity
           AND (birth_date IS NULL OR birth_date <= (now() AT TIME ZONE 'Asia/Kolkata')::date - interval '18 years'));

CREATE POLICY guardian_link_by_verified_phone ON patient_link FOR SELECT
    USING (phone IS NOT NULL AND phone = nullif(current_setting('app.patient_phone', true), '')
           AND guardian AND ended_at IS NULL AND consent_method IS NOT NULL AND identity_checked);

-- In the next two, patient_link's own policies limit l to the phone's consented guardian links. The first test keeps
-- the subquery out of staff requests, where app.patient_phone is never set.
CREATE POLICY patient_by_guardian_phone ON patient FOR SELECT
    USING (nullif(current_setting('app.patient_phone', true), '') IS NOT NULL
           AND id IN (SELECT l.patient_id FROM patient_link l));

CREATE POLICY tenant_of_guardian_phone ON tenant FOR SELECT
    USING (nullif(current_setting('app.patient_phone', true), '') IS NOT NULL
           AND id IN (SELECT l.tenant_id FROM patient_link l));
