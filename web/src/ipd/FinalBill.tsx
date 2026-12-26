// DEV-060 the stay's final bill (handbook 9at): after the discharge, the desk makes the draft from the stay's charges
// (the package as one line, what lies outside it, bed days, consumables), may add other charges and mark lines the
// payer does not pay, then finalises. The server works out the split: the payer pays the approved amount at most, the
// patient the rest, and the deposits are spent on the patient's share. The screen sends back the share it showed.
import { useCallback, useEffect, useId, useState } from 'react';
import {
  finaliseStayFinalBill, getStayFinalBill, listFinalBillsWaiting, makeStayFinalBill, setFinalBillPatientOnly,
  type Bill, type FinalBillWaiting, type StayFinalBill,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { AddCharge, printHtml } from '../billing/Billing';
import { t, type Lang } from '../i18n';
import { finalBillProblem } from './finalBill';
import { Preauth } from './Preauth';
import { istTime } from './round';

export function FinalBillsWaiting({ lang, onOpen }: { lang: Lang; onOpen: (w: FinalBillWaiting) => void }) {
  const [list, setList] = useState<FinalBillWaiting[]>([]);
  const id = useId();
  useEffect(() => { listFinalBillsWaiting().then((r) => setList(r.data as FinalBillWaiting[])).catch(() => setList([])); }, []);
  if (list.length === 0) return null;
  return (
    <section className="panel stack wide" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{fill(t('fbWaiting', lang), { n: String(list.length) })}</h2>
      <ul className="note-versions" aria-labelledby={`${id}-h`}>
        {list.map((w) => (
          <li key={w.admissionId}>
            <span><strong>{w.patientName}</strong> · {w.admissionNumber} · {fill(t('fbDischarged', lang), { time: istTime(w.dischargedAt) })}
              {w.bill === 'DRAFT' ? ` · ${t('blDraft', lang)}` : ''}</span>
            <button type="button" className="btn ghost" onClick={() => onOpen(w)}>{fill(t('fbOpen', lang), { name: w.patientName })}</button>
          </li>
        ))}
      </ul>
    </section>
  );
}

export function FinalBillScreen({ lang, admissionId, patientId, patientName, permissions, onClose }: {
  lang: Lang; admissionId: string; patientId?: string; patientName: string; permissions: readonly string[]; onClose: () => void;
}) {
  const [fb, setFb] = useState<StayFinalBill | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const id = useId();
  const load = useCallback(() => { getStayFinalBill(admissionId).then((r) => setFb(r.data as StayFinalBill)).catch((x) => setError(finalBillProblem(x, lang))); }, [admissionId, lang]);
  useEffect(load, [load]);
  const run = async (f: () => Promise<{ data: unknown }>, ok?: string) => {
    setError(null); setDone(null); setBusy(true);
    try { setFb((await f()).data as StayFinalBill); if (ok) setDone(ok); } catch (x) { setError(finalBillProblem(x, lang)); } finally { setBusy(false); }
  };
  const bill = fb?.bill ?? null;
  const draft = bill?.status === 'DRAFT';
  const final = bill?.status === 'FINAL';
  // lines added by hand go through billing, which answers with the bill: reload the split after it
  const runBill = async (f: () => Promise<{ data: unknown }>) => {
    setError(null);
    try { await f(); load(); } catch (x) { setError(finalBillProblem(x, lang)); }
  };
  return (
    <>
      <p><button type="button" className="btn ghost" onClick={onClose}>{t('rbBack', lang)}</button></p>
      <h1>{fill(t('fbTitle', lang), { name: patientName })}</h1>
      {error && <p role="alert" className="notice">{error}</p>}
      {done && <p role="status" className="success">{done}</p>}
      {fb && (
        <section className="panel stack" aria-labelledby={`${id}-h`}>
          <h2 id={`${id}-h`}>{bill?.number ? fill(t('blTitleNumber', lang), { number: bill.number }) : fill(t('fbStay', lang), { number: fb.admissionNumber })}</h2>
          {!fb.discharged && <p className="notice">{t('fbErrNotDischarged', lang)}</p>}
          {fb.preauthWaiting && <p className="notice" role="status">{t('fbErrWaiting', lang)}</p>}
          {fb.preauthRejected && <p className="notice">{t('fbRejected', lang)}</p>}
          {bill && (
            <table className="count-table bill-table">
              <caption className="sr-only">{t('blLines', lang)}</caption>
              <thead><tr><th scope="col">{t('blItem', lang)}</th><th scope="col">{t('blQty', lang)}</th><th scope="col">{t('blRate', lang)}</th>
                <th scope="col">{t('blGst', lang)}</th><th scope="col">{t('blAmount', lang)}</th><th scope="col">{t('fbPatientOnly', lang)}</th></tr></thead>
              <tbody>{bill.lines.map((l) => (
                <tr key={l.id}><th scope="row">{l.description}</th><td>{l.qty}</td><td>{l.unitPrice}</td><td>{l.taxRate}%</td><td>{l.amount}</td>
                  <td>{draft
                    ? <input type="checkbox" checked={l.patientOnly} disabled={busy} aria-label={fill(t('fbPatientOnlyFor', lang), { item: l.description })}
                        onChange={(e) => void run(() => setFinalBillPatientOnly(admissionId, l.id, { patientOnly: e.target.checked, version: bill.version }))} />
                    : l.patientOnly ? t('fbYes', lang) : ''}</td></tr>
              ))}</tbody>
            </table>
          )}
          <dl className="figures" aria-label={t('fbSplit', lang)}>
            <dt><strong>{t('rbTotal', lang)}</strong></dt><dd><strong>₹{fb.total}</strong></dd>
            {fb.payer && <><dt>{fill(t('fbPayerPays', lang), { payer: fb.payer.name })}</dt><dd>₹{fb.payerShare}</dd>
              <dt>{t('fbApproved', lang)}</dt><dd>₹{fb.payer.approved} ({fb.payer.reference})</dd></>}
            <dt><strong>{t('fbPatientPays', lang)}</strong></dt><dd><strong>₹{fb.patientShare}</strong></dd>
            <dt>{t('rbHeld', lang)}</dt><dd>₹{fb.depositHeld}</dd>
            <dt><strong>{t('fbDue', lang)}</strong></dt><dd><strong>₹{fb.patientDue}</strong></dd>
            {fb.depositLeft !== '0.00' && <><dt>{t('fbLeft', lang)}</dt><dd>₹{fb.depositLeft}</dd></>}
          </dl>
          <div className="actions">
            {fb.discharged && !final && <button type="button" className="btn" disabled={busy} onClick={() => void run(() => makeStayFinalBill(admissionId))}>
              {t(bill ? 'fbRefresh' : 'fbMake', lang)}</button>}
            {draft && <button type="button" className="btn primary" disabled={busy || fb.preauthWaiting}
              onClick={() => void run(() => finaliseStayFinalBill(admissionId, { version: bill.version, payerShare: fb.payerShare }), t('fbFinalised', lang))}>{t('fbFinalise', lang)}</button>}
            {bill && <button type="button" className="btn" onClick={() => void printHtml(`/api/bills/${bill.id}/print`).catch((x) => setError(finalBillProblem(x, lang)))}>{t('blPrint', lang)}</button>}
          </div>
          {final && fb.depositLeft !== '0.00' && <p className="muted">{t('fbRefundHint', lang)}</p>}
        </section>
      )}
      {draft && bill && <section className="panel stack"><AddCharge lang={lang} bill={bill as Bill} canDiscount={permissions.includes('BILL_DISCOUNT')} run={runBill} /></section>}
      {fb && <Preauth lang={lang} admissionId={admissionId} patientId={patientId} permissions={permissions} locked={final} onChange={load} />}
    </>
  );
}
