-- Two hospitals and three patients, for rls_check.sql. Runs as amracare_owner.
\set ON_ERROR_STOP on
ALTER TABLE tenant NO FORCE ROW LEVEL SECURITY;
INSERT INTO tenant(id, name) VALUES ('00000000-0000-7000-8000-00000000000a', 'Hospital A'), ('00000000-0000-7000-8000-00000000000b', 'Clinic B');
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
BEGIN; SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
INSERT INTO patient(id, tenant_id, mrn, full_name) VALUES
  (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', 'A-1', 'Patient One'),
  (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', 'A-2', 'Patient Two');
COMMIT;
BEGIN; SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b';
INSERT INTO patient(id, tenant_id, mrn, full_name) VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000b', 'B-1', 'Patient Three');
COMMIT;
