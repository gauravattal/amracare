-- DEV-027: the token queue (queue_session, queue_token) is tenant-isolated, and a number is never given twice in a
-- session. Run as amracare_app after schedule_check.sql (which adds hospital A's branch and doctor).
-- Prints: 1 1 (A sees its queue and token), 0 0 (B sees nothing).
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
INSERT INTO queue_session (tenant_id, session_key, session_date, facility_id, doctor_id)
  VALUES ('00000000-0000-7000-8000-00000000000a', 'R:q:2027-01-04', '2027-01-04', '00000000-0000-7000-8000-0000000000fa',
          '00000000-0000-7000-8000-0000000000d1');
INSERT INTO queue_token (id, tenant_id, facility_id, doctor_id, session_key, session_date, number, patient_id, kind, sort_key, issued_at, issued_by)
  SELECT gen_random_uuid(), tenant_id, '00000000-0000-7000-8000-0000000000fa', '00000000-0000-7000-8000-0000000000d1',
         'R:q:2027-01-04', '2027-01-04', 1, id, 'WALK_IN', 1, now(), 'check' FROM patient WHERE mrn = 'A-1';
SELECT count(*) FROM queue_session;   -- expect 1
SELECT count(*) FROM queue_token;     -- expect 1
COMMIT;
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b';
SELECT count(*) FROM queue_session;   -- expect 0
SELECT count(*) FROM queue_token;     -- expect 0
COMMIT;
