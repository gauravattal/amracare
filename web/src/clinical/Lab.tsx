// DEV-033 investigations on the doctor's desk (handbook 9p). LabPanel, under a visit's note and prescription: the
// visit's orders with each test's state, results (summary, abnormal, corrections, review) with Open report and Mark
// reviewed; for the doctor, find tests in the hospital's list, Urgent, a note for the lab, and Order tests; cancel a
// waiting test with a reason. LabToReview, above the desk: the branch's results no doctor has reviewed yet.
import { useCallback, useEffect, useId, useState } from 'react';
import {
  cancelLabItem, listLabResultsToReview, listVisitLabOrders, orderLabTests, reviewLabResult, searchLabTests,
  type LabItem, type LabOrder, type LabTest, type LabWork,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { categoryText, labProblem, labStatusText, openResult, sizeText } from './lab';
import { whenText } from './notes';

export function LabPanel({ lang, encounterId, canOrder }: { lang: Lang; encounterId: string; canOrder: boolean }) {
  const [orders, setOrders] = useState<LabOrder[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [picking, setPicking] = useState(false);
  const id = useId();
  const load = useCallback(() => {
    listVisitLabOrders(encounterId).then((r) => setOrders(r.data as LabOrder[])).catch((e) => { setOrders([]); setError(labProblem(e, lang)); });
  }, [encounterId, lang]);
  useEffect(load, [load]);
  if (orders === null) return null;
  return (
    <section className="lab" aria-labelledby={`${id}-h`}>
      <h4 id={`${id}-h`} className="plain">{t('labTitle', lang)}</h4>
      {error && <p role="alert" className="notice">{error}</p>}
      {orders.length === 0 && !picking && <p className="muted">{t('labNone', lang)}</p>}
      {orders.map((o) => (
        <div key={o.id} className="lab-order">
          <p className="small muted">{fill(t('labOrdered', lang), { when: whenText(o.orderedAt, lang), name: o.orderedByName })}
            {o.urgency === 'URGENT' && <span className="pill warn">{t('labUrgent', lang)}</span>}{o.note && <> · {o.note}</>}</p>
          <ul className="results">
            {o.items.map((i) => <LabItemRow key={i.id} lang={lang} item={i} canOrder={canOrder} onChange={load} onError={setError} />)}
          </ul>
        </div>
      ))}
      {canOrder && (picking
        ? <LabOrderForm lang={lang} encounterId={encounterId} onDone={(ok) => { setPicking(false); if (ok) load(); }} />
        : <div className="actions"><button type="button" className="btn" onClick={() => setPicking(true)}>{t('labOrder', lang)}</button></div>)}
    </section>
  );
}

function LabItemRow({ lang, item, canOrder, onChange, onError }: {
  lang: Lang; item: LabItem; canOrder: boolean; onChange: () => void; onError: (s: string | null) => void;
}) {
  const [cancelling, setCancelling] = useState(false);
  const [reason, setReason] = useState('');
  const [comment, setComment] = useState('');
  const id = useId();
  const r = item.result;
  const act = async (f: () => Promise<unknown>) => { onError(null); try { await f(); onChange(); } catch (e) { onError(labProblem(e, lang)); } };
  return (
    <li className="stack">
      <div className="row-between">
        <span><strong>{item.testName}</strong> <span className="muted small">{categoryText(item.category, lang)}</span>
          <span className={`pill${item.status === 'ORDERED' ? ' warn' : ''}`}>{labStatusText(item.status, lang)}</span>
          {r?.abnormal && <span className="flag critical">{t('labAbnormal', lang)}</span>}</span>
        {r && <button type="button" className="btn ghost" aria-label={`${t('labOpen', lang)}: ${item.testName}`}
          onClick={() => void openResult(r.id).catch((e) => onError(labProblem(e, lang)))}>{t('labOpen', lang)}</button>}
      </div>
      {item.status === 'CANCELLED' && <p className="small muted">{item.cancelReason}</p>}
      {r && (
        <p className="small">
          {r.summary && <>{r.summary} · </>}{r.fileName} ({sizeText(r.size)}) · {whenText(r.uploadedAt, lang)} · {r.uploadedByName}
          {r.correctionReason && <> · <strong>{fill(t('labCorrected', lang), { reason: r.correctionReason })}</strong></>}
          {r.reviewedAt && r.reviewedByName && <><br />{fill(t('labReviewed', lang), { name: r.reviewedByName, when: whenText(r.reviewedAt, lang) })}{r.reviewComment && <> · {r.reviewComment}</>}</>}
        </p>
      )}
      {item.earlier.length > 0 && (
        <details className="more"><summary>{fill(t('labEarlier', lang), { n: item.earlier.length })}</summary>
          <ul className="note-versions">{item.earlier.map((x) => (
            <li key={x.id}>{x.summary ?? x.fileName} · {whenText(x.uploadedAt, lang)}
              <button type="button" className="btn ghost" onClick={() => void openResult(x.id).catch((e) => onError(labProblem(e, lang)))}>{t('labOpen', lang)}</button></li>
          ))}</ul>
        </details>
      )}
      {canOrder && r && !r.reviewedAt && (
        <div className="actions">
          <div className="field inline"><label htmlFor={`${id}-c`}>{t('labReviewComment', lang)}</label>
            <input id={`${id}-c`} value={comment} maxLength={300} lang={lang} onChange={(e) => setComment(e.target.value)} /></div>
          <button type="button" className="btn" onClick={() => void act(() => reviewLabResult(r.id, { comment: comment.trim() || undefined }))}>{t('labReview', lang)}</button>
        </div>
      )}
      {canOrder && item.status === 'ORDERED' && (cancelling ? (
        <div className="actions">
          <div className="field inline"><label htmlFor={`${id}-r`}>{t('labCancelReason', lang)}</label>
            <input id={`${id}-r`} value={reason} maxLength={300} lang={lang} onChange={(e) => setReason(e.target.value)} /></div>
          <button type="button" className="btn" disabled={!reason.trim()} onClick={() => void act(() => cancelLabItem(item.id, { reason: reason.trim() }))}>{t('labCancel', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setCancelling(false)}>{t('cancel', lang)}</button>
        </div>
      ) : <div className="actions"><button type="button" className="btn ghost" onClick={() => setCancelling(true)}>{t('labCancel', lang)}</button></div>)}
    </li>
  );
}

function LabOrderForm({ lang, encounterId, onDone }: { lang: Lang; encounterId: string; onDone: (ordered: boolean) => void }) {
  const [q, setQ] = useState('');
  const [found, setFound] = useState<LabTest[] | null>(null);
  const [chosen, setChosen] = useState<LabTest[]>([]);
  const [urgent, setUrgent] = useState(false);
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  useEffect(() => {
    if (q.trim().length < 2) { setFound(null); return; }
    const h = setTimeout(() => { searchLabTests({ q: q.trim(), limit: 8 }).then((r) => setFound(r.data as LabTest[])).catch(() => setFound([])); }, 250);
    return () => clearTimeout(h);
  }, [q]);
  const order = async () => {
    setBusy(true); setError(null);
    try {
      await orderLabTests(encounterId, { testIds: chosen.map((c) => c.id), urgency: urgent ? 'URGENT' : 'ROUTINE', note: note.trim() || undefined });
      onDone(true);
    } catch (e) { setError(labProblem(e, lang)); } finally { setBusy(false); }
  };
  return (
    <div className="lab-form stack">
      {chosen.length > 0 && (
        <ul className="rx-found" aria-label={t('labOrder', lang)}>
          {chosen.map((c) => (
            <li key={c.id} className="row-between"><span>{c.name} <span className="muted small">{c.code}</span></span>
              <button type="button" className="btn ghost" aria-label={`${t('rxRemove', lang)}: ${c.name}`} onClick={() => setChosen(chosen.filter((x) => x.id !== c.id))}>{t('rxRemove', lang)}</button></li>
          ))}
        </ul>
      )}
      <div className="field">
        <label htmlFor={`${id}-q`}>{t('labAddTest', lang)}</label>
        <input id={`${id}-q`} type="search" value={q} autoComplete="off" onChange={(e) => setQ(e.target.value)} aria-describedby={`${id}-hint`} />
        <p id={`${id}-hint`} className="muted small">{t('labSearchHint', lang)}</p>
      </div>
      {found && (found.length === 0 ? <p className="muted small">{t('labNoMatch', lang)}</p> : (
        <ul className="rx-found" aria-label={t('labAddTest', lang)}>
          {found.filter((f) => !chosen.some((c) => c.id === f.id)).map((f) => (
            <li key={f.id}><button type="button" className="btn ghost" onClick={() => { setChosen([...chosen, f]); setQ(''); setFound(null); }}>
              {f.name} ({f.code})</button></li>
          ))}
        </ul>
      ))}
      <label className="choice"><input type="checkbox" checked={urgent} onChange={(e) => setUrgent(e.target.checked)} /> {t('labUrgent', lang)}</label>
      <div className="field"><label htmlFor={`${id}-n`}>{t('labNote', lang)}</label>
        <input id={`${id}-n`} value={note} maxLength={300} lang={lang} onChange={(e) => setNote(e.target.value)} /></div>
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button type="button" className="btn primary" disabled={busy || chosen.length === 0} onClick={() => void order()}>{t('labOrder', lang)}</button>
        <button type="button" className="btn ghost" onClick={() => onDone(false)}>{t('cancel', lang)}</button>
      </div>
    </div>
  );
}

/** The branch's results waiting for a doctor's review, abnormal first. */
export function LabToReview({ lang, refresh }: { lang: Lang; refresh?: number }) {
  const [rows, setRows] = useState<LabWork[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const load = useCallback(() => { listLabResultsToReview().then((r) => setRows(r.data as LabWork[])).catch(() => setRows([])); }, []);
  useEffect(load, [load, refresh]);
  if (rows === null) return null;
  return (
    <details className="more lab-review">
      <summary>{t('labToReview', lang)} ({rows.length})</summary>
      {error && <p role="alert" className="notice">{error}</p>}
      {rows.length === 0 ? <p className="muted">{t('labToReviewNone', lang)}</p> : (
        <ul className="results">
          {rows.map((w) => (
            <li key={w.itemId} className="stack">
              <div className="row-between">
                <span><strong>{w.patientName}</strong> · {w.patientNumber} · {w.testName}{w.abnormal && <span className="flag critical">{t('labAbnormal', lang)}</span>}
                  <span className="muted small"> · {w.summary ?? ''} {w.uploadedAt ? `· ${whenText(w.uploadedAt, lang)}` : ''}</span></span>
                <span className="actions">
                  <button type="button" className="btn ghost" aria-label={`${t('labOpen', lang)}: ${w.patientName}, ${w.testName}`}
                    onClick={() => void openResult(w.resultId!).catch((e) => setError(labProblem(e, lang)))}>{t('labOpen', lang)}</button>
                  <button type="button" className="btn" aria-label={`${t('labReview', lang)}: ${w.patientName}, ${w.testName}`}
                    onClick={() => void reviewLabResult(w.resultId!, {}).then(load).catch((e) => setError(labProblem(e, lang)))}>{t('labReview', lang)}</button>
                </span>
              </div>
            </li>
          ))}
        </ul>
      )}
    </details>
  );
}
