-- DEV-025, DEV-026: doctors, timetable, exceptions, appointments and the waitlist are tenant-isolated. Run as amracare_app.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000a';
INSERT INTO facility (id, tenant_id, name) VALUES ('00000000-0000-7000-8000-0000000000fa', '00000000-0000-7000-8000-00000000000a', 'A main');
INSERT INTO doctor (id, tenant_id, full_name, specialty) VALUES ('00000000-0000-7000-8000-0000000000d1', '00000000-0000-7000-8000-00000000000a', 'Dr. A', 'General');
INSERT INTO schedule_rule (id, tenant_id, doctor_id, facility_id, weekday, start_time, end_time, slot_minutes, valid_from, created_by)
  VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-0000000000d1',
          '00000000-0000-7000-8000-0000000000fa', 1, '10:00', '13:00', 10, current_date, 'check');
INSERT INTO schedule_exception (id, tenant_id, doctor_id, kind, from_date, to_date, reason, created_by)
  VALUES (gen_random_uuid(), '00000000-0000-7000-8000-00000000000a', '00000000-0000-7000-8000-0000000000d1', 'LEAVE',
          current_date, current_date, 'check', 'check');
INSERT INTO appointment (id, tenant_id, facility_id, doctor_id, patient_id, session_key, session_date, slot_start, slot_minutes,
                         source, booked_at, booked_by)
  SELECT gen_random_uuid(), tenant_id, '00000000-0000-7000-8000-0000000000fa', '00000000-0000-7000-8000-0000000000d1', id,
         'R:x:2027-01-04', '2027-01-04', '2027-01-04 10:00', 10, 'DESK', now(), 'check' FROM patient WHERE mrn = 'A-1';
INSERT INTO waitlist_entry (id, tenant_id, facility_id, doctor_id, patient_id, session_key, session_date, created_at, created_by)
  SELECT gen_random_uuid(), tenant_id, '00000000-0000-7000-8000-0000000000fa', '00000000-0000-7000-8000-0000000000d1', id,
         'R:x:2027-01-04', '2027-01-04', now(), 'check' FROM patient WHERE mrn = 'A-2';
SELECT count(*) FROM doctor;               -- expect 1
SELECT count(*) FROM schedule_rule;        -- expect 1
SELECT count(*) FROM schedule_exception;   -- expect 1
SELECT count(*) FROM appointment;          -- expect 1
SELECT count(*) FROM waitlist_entry;       -- expect 1
COMMIT;
BEGIN;
SET LOCAL app.tenant_id = '00000000-0000-7000-8000-00000000000b';
SELECT count(*) FROM doctor;               -- expect 0
SELECT count(*) FROM schedule_rule;        -- expect 0
SELECT count(*) FROM schedule_exception;   -- expect 0
SELECT count(*) FROM appointment;          -- expect 0
SELECT count(*) FROM waitlist_entry;       -- expect 0
COMMIT;
