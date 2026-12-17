-- Patient-app access by verified phone (DEV-022, EC-01). Run as amracare_app after the seed.
-- app.patient_phone opens only rows with exactly that number, only for reading.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL app.patient_phone = '+919800000001';
SELECT count(*) AS phone_sees_patients FROM patient;                       -- expect 2 (A-1 and B-1)
SELECT count(*) AS phone_sees_hospitals FROM tenant;                       -- expect 2
UPDATE patient SET full_name = 'changed' WHERE phone = '+919800000001';    -- expect UPDATE 0
SELECT count(*) AS changed FROM patient WHERE full_name = 'changed';       -- expect 0
COMMIT;
BEGIN;
SET LOCAL app.patient_phone = '';
SELECT count(*) AS empty_phone_sees FROM patient;                          -- expect 0
COMMIT;
