-- DEV-008 checks, run as amracare_app after rls_seed.sql. Each SELECT prints one number.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
INSERT INTO audit_event(id, tenant_id, actor_id, action, entity_type) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', 'u1', 'patient.registered', 'patient');
INSERT INTO access_log(id, tenant_id, actor_id, patient_id, resource, purpose) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', 'u1', gen_random_uuid(), 'consultation', 'treatment');
SELECT count(*) FROM audit_event;                                     -- expect 1
SELECT count(*) FROM access_log;                                      -- expect 1
COMMIT;
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b';
SELECT count(*) FROM audit_event;                                     -- expect 0 (other hospital)
COMMIT;
