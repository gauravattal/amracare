-- Cross-tenant isolation check (EC-66). Run as amracare_app after V1 and the seed below.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
SELECT count(*) AS a_sees_patients FROM patient;                   -- expect 2
SELECT count(*) AS a_sees_tenants FROM tenant;                     -- expect 1
COMMIT;
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b';
SELECT count(*) AS b_sees_patients FROM patient;                   -- expect 1
SELECT count(*) AS b_sees_a_by_mrn FROM patient WHERE mrn = 'A-1'; -- expect 0
COMMIT;
SELECT count(*) AS no_tenant_sees FROM patient;                    -- expect 0 (fails closed)
