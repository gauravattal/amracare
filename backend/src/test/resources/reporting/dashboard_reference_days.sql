-- DEV-044 reference report (done-when: the dashboard's numbers match it). The figures for each day, straight from
-- the business tables and written independently of DashboardRefresher: one correlated count per figure, statuses
-- listed rather than excluded, timezone() rather than AT TIME ZONE. Run inside a tenant scope.
-- Parameters: :ids (branch ids as a uuid[] literal, '{…}'), :from, :to (dates).
SELECT g.day,
  (SELECT count(*) FROM patient p WHERE p.registered_facility_id = ANY(CAST(:ids AS uuid[])) AND timezone('Asia/Kolkata', p.created_at)::date = g.day) AS new_patients,
  (SELECT count(*) FROM queue_token q WHERE q.facility_id = ANY(CAST(:ids AS uuid[])) AND q.session_date = g.day
                                        AND q.status IN ('WAITING', 'CALLED', 'DONE', 'SKIPPED', 'NO_SHOW')) AS tokens,
  (SELECT count(*) FROM queue_token q WHERE q.facility_id = ANY(CAST(:ids AS uuid[])) AND q.session_date = g.day AND q.status = 'DONE') AS seen,
  (SELECT count(*) FROM queue_token q WHERE q.facility_id = ANY(CAST(:ids AS uuid[])) AND q.session_date = g.day AND q.status = 'NO_SHOW') AS no_show,
  (SELECT count(*) FROM encounter e WHERE e.facility_id = ANY(CAST(:ids AS uuid[])) AND timezone('Asia/Kolkata', e.care_started_at)::date = g.day) AS consultations,
  (SELECT count(*) FROM bill b WHERE b.facility_id = ANY(CAST(:ids AS uuid[])) AND b.finalised_at IS NOT NULL
                                 AND timezone('Asia/Kolkata', b.finalised_at)::date = g.day) AS bills,
  (SELECT coalesce(sum(b.payable_paise), 0) FROM bill b WHERE b.facility_id = ANY(CAST(:ids AS uuid[])) AND b.finalised_at IS NOT NULL
                                 AND timezone('Asia/Kolkata', b.finalised_at)::date = g.day) AS billed,
  (SELECT coalesce(sum(l.qty * l.unit_price_paise - l.discount_paise), 0) FROM bill b JOIN bill_line l ON l.bill_id = b.id
     WHERE b.facility_id = ANY(CAST(:ids AS uuid[])) AND l.source = 'DISPENSE' AND l.removed = false AND b.finalised_at IS NOT NULL
       AND timezone('Asia/Kolkata', b.finalised_at)::date = g.day) AS pharmacy,
  (SELECT coalesce(sum(c.amount_paise), 0) FROM bill_credit_note c WHERE c.facility_id = ANY(CAST(:ids AS uuid[])) AND c.kind = 'DISCOUNT' AND c.number IS NOT NULL
                                 AND timezone('Asia/Kolkata', c.decided_at)::date = g.day) AS discount,
  (SELECT coalesce(sum(c.amount_paise), 0) FROM bill_credit_note c WHERE c.facility_id = ANY(CAST(:ids AS uuid[])) AND c.kind = 'CANCEL' AND c.number IS NOT NULL
                                 AND timezone('Asia/Kolkata', c.decided_at)::date = g.day) AS cancelled,
  (SELECT coalesce(sum(m.amount_paise), 0) FROM payment m WHERE m.facility_id = ANY(CAST(:ids AS uuid[])) AND m.method = 'CASH' AND m.number IS NOT NULL
                                 AND timezone('Asia/Kolkata', m.paid_at)::date = g.day) AS cash,
  (SELECT coalesce(sum(m.amount_paise), 0) FROM payment m WHERE m.facility_id = ANY(CAST(:ids AS uuid[])) AND m.method = 'UPI' AND m.number IS NOT NULL
                                 AND timezone('Asia/Kolkata', m.paid_at)::date = g.day) AS upi,
  (SELECT coalesce(sum(m.amount_paise), 0) FROM payment m WHERE m.facility_id = ANY(CAST(:ids AS uuid[])) AND m.method = 'CARD' AND m.number IS NOT NULL
                                 AND timezone('Asia/Kolkata', m.paid_at)::date = g.day) AS card,
  (SELECT coalesce(sum(r.amount_paise), 0) FROM refund r WHERE r.facility_id = ANY(CAST(:ids AS uuid[]))
                                 AND timezone('Asia/Kolkata', r.created_at)::date = g.day) AS refunds
FROM (SELECT d::date AS day FROM generate_series(CAST(:from AS date), CAST(:to AS date), interval '1 day') d) g
ORDER BY g.day
