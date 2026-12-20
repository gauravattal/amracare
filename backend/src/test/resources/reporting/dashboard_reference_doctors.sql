-- DEV-044 reference report: OPD tokens by doctor for the period. Parameters as dashboard_reference_days.sql.
SELECT d.id AS doctor_id, d.full_name,
       count(*) FILTER (WHERE q.status IN ('WAITING', 'CALLED', 'DONE', 'SKIPPED', 'NO_SHOW')) AS tokens,
       count(*) FILTER (WHERE q.status = 'DONE') AS seen,
       count(*) FILTER (WHERE q.status = 'NO_SHOW') AS no_show
FROM doctor d JOIN queue_token q ON q.doctor_id = d.id
WHERE q.facility_id = ANY(CAST(:ids AS uuid[])) AND q.session_date >= CAST(:from AS date) AND q.session_date <= CAST(:to AS date)
GROUP BY d.id, d.full_name
HAVING count(*) FILTER (WHERE q.status IN ('WAITING', 'CALLED', 'DONE', 'SKIPPED', 'NO_SHOW')) > 0
ORDER BY d.id
