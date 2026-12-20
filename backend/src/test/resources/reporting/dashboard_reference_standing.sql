-- DEV-044 reference report: what stands now. Dues: for each final bill, what is left after approved credit notes and
-- the money put on it, where that is above zero. Advances: all money received less all money put anywhere.
-- Parameter: :ids (branch ids, uuid[]).
SELECT
  (SELECT coalesce(sum(left_paise), 0) FROM (
     SELECT b.payable_paise - coalesce(cn.paise, 0) - coalesce(al.paise, 0) AS left_paise
     FROM bill b
     LEFT JOIN (SELECT bill_id, sum(amount_paise) AS paise FROM bill_credit_note WHERE number IS NOT NULL GROUP BY bill_id) cn ON cn.bill_id = b.id
     LEFT JOIN (SELECT bill_id, sum(amount_paise) AS paise FROM payment_allocation WHERE bill_id IS NOT NULL GROUP BY bill_id) al ON al.bill_id = b.id
     WHERE b.facility_id = ANY(CAST(:ids AS uuid[])) AND b.status = 'FINAL') x WHERE left_paise > 0) AS dues,
  (SELECT count(*) FROM (
     SELECT b.payable_paise - coalesce(cn.paise, 0) - coalesce(al.paise, 0) AS left_paise
     FROM bill b
     LEFT JOIN (SELECT bill_id, sum(amount_paise) AS paise FROM bill_credit_note WHERE number IS NOT NULL GROUP BY bill_id) cn ON cn.bill_id = b.id
     LEFT JOIN (SELECT bill_id, sum(amount_paise) AS paise FROM payment_allocation WHERE bill_id IS NOT NULL GROUP BY bill_id) al ON al.bill_id = b.id
     WHERE b.facility_id = ANY(CAST(:ids AS uuid[])) AND b.status = 'FINAL') x WHERE left_paise > 0) AS dues_bills,
  (SELECT coalesce(sum(amount_paise), 0) FROM payment WHERE facility_id = ANY(CAST(:ids AS uuid[])) AND number IS NOT NULL)
    - (SELECT coalesce(sum(amount_paise), 0) FROM payment_allocation WHERE facility_id = ANY(CAST(:ids AS uuid[]))) AS advances
