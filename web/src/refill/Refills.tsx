// DEV-091 refills (handbook 9bh). RefillsToDecide (doctor desk, PRESCRIPTION_WRITE): refill requests from the patient
// app with the medicines of the prescription in force; Approve (an optional note) or Decline (a reason the patient
// is told). RefillsToPrepare (pharmacy, DISPENSE): approved refills to prepare (Mark ready: the patient is told to
// collect) and ready ones (Collected).
import { useCallback, useEffect, useId, useState } from 'react';
import { ApiProblem } from '../api/client';
import { approveRefill, declineRefill, listRefills, refillCollected, refillReady, type Refill } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = { 'refill-state': 'rfErrState', 'rx-changed': 'rfErrChanged', 'refill-not-found': 'rfErrState' };
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 400) return t('rfErrReason', lang);
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  return t('suFailed', lang);
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

function Who({ r, lang }: { r: Refill; lang: Lang }) {
  return (
    <>
      <strong>{r.patientName}</strong>{r.patientNumber && <span className="muted"> · {r.patientNumber}</span>}
      <span className="muted small"> · {fill(t('rfAsked', lang), { at: when(r.requestedAt, lang) })} · {fill(t('rfRx', lang), { doctor: r.doctorName ?? '', at: when(r.prescribedAt, lang) })}</span>
      <br /><span>{r.medicines.join(', ')}</span>
      {r.note && <><br /><span className="muted">{fill(t('rfNote', lang), { note: r.note })}</span></>}
    </>
  );
}

export function RefillsToDecide({ lang }: { lang: Lang }) {
  const [list, setList] = useState<Refill[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [declining, setDeclining] = useState<string | null>(null);
  const [reason, setReason] = useState('');
  const id = useId();
  const load = useCallback(() => { listRefills({ state: 'REQUESTED' }).then((r) => setList(r.data as Refill[])).catch(() => setList([])); }, []);
  useEffect(() => { load(); }, [load]);
  if (list.length === 0 && !error) return null;
  const act = (p: Promise<unknown>) => p.then(() => { setDeclining(null); setReason(''); setError(null); load(); }).catch((x) => setError(problem(x, lang)));
  return (
    <section aria-labelledby={`${id}-h`} className="panel stack-gap">
      <h2 id={`${id}-h`}>{fill(t('rfToDecide', lang), { n: String(list.length) })}</h2>
      {error && <p role="alert" className="notice">{error}</p>}
      <ul className="results" aria-label={t('rfToDecideList', lang)}>
        {list.map((r) => (
          <li key={r.id} className="stack">
            <span><Who r={r} lang={lang} /></span>
            {declining === r.id ? (
              <form className="stack" aria-label={fill(t('rfDeclineFor', lang), { name: r.patientName })}
                onSubmit={(e) => { e.preventDefault(); void act(declineRefill(r.id, { reason })); }}>
                <label htmlFor={`${id}-${r.id}`}>{t('rfReason', lang)}</label>
                <input id={`${id}-${r.id}`} value={reason} onChange={(e) => setReason(e.target.value)} minLength={5} maxLength={300} required />
                <p className="row-gap">
                  <button type="submit" className="btn primary">{t('rfDecline', lang)}</button>
                  <button type="button" className="btn" onClick={() => setDeclining(null)}>{t('cancel', lang)}</button>
                </p>
              </form>
            ) : (
              <p className="row-gap">
                <button type="button" className="btn primary" onClick={() => void act(approveRefill(r.id, {}))}>{t('rfApprove', lang)}<span className="sr-only"> {r.patientName}</span></button>
                <button type="button" className="btn" onClick={() => { setDeclining(r.id); setReason(''); }}>{t('rfDecline', lang)}<span className="sr-only"> {r.patientName}</span></button>
              </p>
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}

export function RefillsToPrepare({ lang }: { lang: Lang }) {
  const [approved, setApproved] = useState<Refill[]>([]);
  const [ready, setReady] = useState<Refill[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const load = useCallback(() => {
    listRefills({ state: 'APPROVED' }).then((r) => setApproved(r.data as Refill[])).catch(() => setApproved([]));
    listRefills({ state: 'READY' }).then((r) => setReady(r.data as Refill[])).catch(() => setReady([]));
  }, []);
  useEffect(() => { load(); }, [load]);
  const act = (p: Promise<unknown>, msg: string) => p.then(() => { setNotice(msg); setError(null); load(); }).catch((x) => setError(problem(x, lang)));
  return (
    <section aria-labelledby="rf-p-h" className="panel stack-gap">
      <h2 id="rf-p-h">{t('rfPharmacy', lang)}</h2>
      <p className="muted">{t('rfPharmacyLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {notice && <p role="status" className="success">{notice}</p>}
      {approved.length === 0 && ready.length === 0 && <p className="muted">{t('rfNone', lang)}</p>}
      {approved.length > 0 && <h3>{t('rfToPrepare', lang)}</h3>}
      <ul className="results" aria-label={t('rfToPrepare', lang)}>
        {approved.map((r) => (
          <li key={r.id} className="stack">
            <span><Who r={r} lang={lang} /></span>
            <p><button type="button" className="btn primary" onClick={() => void act(refillReady(r.id), fill(t('rfReadyDone', lang), { name: r.patientName }))}>
              {t('rfMarkReady', lang)}<span className="sr-only"> {r.patientName}</span></button></p>
          </li>
        ))}
      </ul>
      {ready.length > 0 && <h3>{t('rfWaitingCollect', lang)}</h3>}
      <ul className="results" aria-label={t('rfWaitingCollect', lang)}>
        {ready.map((r) => (
          <li key={r.id} className="stack">
            <span><Who r={r} lang={lang} /></span>
            <p><button type="button" className="btn" onClick={() => void act(refillCollected(r.id), fill(t('rfCollectedDone', lang), { name: r.patientName }))}>
              {t('rfCollected', lang)}<span className="sr-only"> {r.patientName}</span></button></p>
          </li>
        ))}
      </ul>
    </section>
  );
}
