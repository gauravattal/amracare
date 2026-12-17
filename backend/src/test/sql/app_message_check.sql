-- DEV-026A: the patient app's inbox (app_message) and the hospital message setting (notification_setting).
-- Seeds as the owner role is not possible under FORCE RLS without a tenant, so rows are added with each hospital set.
-- Prints, in order (run_rls_check.sh compares them):
--   1  hospital A sees its own message
--   0  hospital B does not see A's message
--   1  the verified phone sees its message (no hospital set)
--   0  another verified phone sees nothing
--   1  the verified phone may mark it read
--   0  another verified phone marks nothing read
--   1  hospital A sees its setting
--   0  hospital B does not see A's setting
\set ON_ERROR_STOP 1
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
INSERT INTO app_message (id, tenant_id, notification_id, phone, hospital, template_code, category, body)
VALUES ('00000000-0000-7000-8000-0000000a0001', '00000000-0000-7000-8000-00000000000a', gen_random_uuid(), '+919811100001',
        'Hospital A', 'opd.token_issued', 'service', 'Token 11');
INSERT INTO notification_setting (tenant_id, fallback, updated_by) VALUES ('00000000-0000-7000-8000-00000000000a', 'SMS', 'check');
COMMIT;
BEGIN; SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a'; SELECT count(*) FROM app_message; COMMIT;
BEGIN; SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM app_message; COMMIT;
BEGIN; SET LOCAL app.patient_phone = '+919811100001'; SELECT count(*) FROM app_message; COMMIT;
BEGIN; SET LOCAL app.patient_phone = '+919811100002'; SELECT count(*) FROM app_message; COMMIT;
BEGIN; SET LOCAL app.patient_phone = '+919811100001';
WITH u AS (UPDATE app_message SET read_at = now() RETURNING 1) SELECT count(*) FROM u; COMMIT;
BEGIN; SET LOCAL app.patient_phone = '+919811100002';
WITH u AS (UPDATE app_message SET read_at = now() RETURNING 1) SELECT count(*) FROM u; COMMIT;
BEGIN; SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a'; SELECT count(*) FROM notification_setting; COMMIT;
BEGIN; SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b'; SELECT count(*) FROM notification_setting; COMMIT;
