-- Patient-app proxy access through guardian links (DEV-023, EC-07). Run as amracare_app after rls_check.sql.
-- Adds two children to Hospital A, then checks what each verified phone can read.
--   Child One: carries +919800000001 (the parent's phone) and has a consented guardian link with +919800000003.
--   Child Two: no phone; a guardian link with +919800000003 but no consent yet; a family link with +919800000004.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
INSERT INTO patient(id, tenant_id, mrn, full_name, phone, birth_date) VALUES
  ('00000000-0000-7000-8000-0000000000c1', '00000000-0000-7000-8000-00000000000a', 'C-1', 'Child One', '+919800000001', current_date - 5 * 365),
  ('00000000-0000-7000-8000-0000000000c2', '00000000-0000-7000-8000-00000000000a', 'C-2', 'Child Two', NULL, current_date - 8 * 365);
INSERT INTO patient_link(id, tenant_id, patient_id, name, phone, relation, guardian, consent_method, identity_checked, consent_at, consent_by, created_by) VALUES
  (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-0000000000c1', 'Parent', '+919800000003', 'MOTHER', true, 'SIGNED_FORM', true, now(), 'check', 'check');
INSERT INTO patient_link(id, tenant_id, patient_id, name, phone, relation, guardian, created_by) VALUES
  (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-0000000000c2', 'Parent', '+919800000003', 'MOTHER', true, 'check'),
  (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-0000000000c2', 'Uncle', '+919800000004', 'RELATIVE', false, 'check');
COMMIT;

BEGIN;
SET LOCAL app.patient_phone = '+919800000001';
SELECT count(*) AS parent_phone_on_child_record FROM patient;           -- expect 2 (A-1, B-1; not Child One)
COMMIT;
BEGIN;
SET LOCAL app.patient_phone = '+919800000003';
SELECT count(*) AS guardian_sees_patients FROM patient;                  -- expect 1 (Child One; Child Two has no consent)
SELECT count(*) AS guardian_sees_hospitals FROM tenant;                  -- expect 1
SELECT count(*) AS guardian_sees_links FROM patient_link;                -- expect 1
UPDATE patient_link SET note = 'changed';                                -- expect UPDATE 0
SELECT count(*) AS changed FROM patient_link WHERE note = 'changed';     -- expect 0
COMMIT;
BEGIN;
SET LOCAL app.patient_phone = '+919800000004';
SELECT count(*) AS family_link_sees FROM patient;                        -- expect 0
COMMIT;
