// DEV-029 OPD / Doctor desk (CONSULT_WRITE): pick a session; the patient with the doctor with allergies, the visit's
// vitals with every value against its usual range (out-of-range ones marked), earlier readings, and Call next; then
// the waiting line with each patient's flags, so the doctor sees who needs attention. Follows the queue live and
// reloads every 15 s. DEV-030: the visit note for the patient with the doctor, their past visits, and the branch's
// notes still waiting for a signature (Notes.tsx). DEV-031: the prescription under the note (Prescription.tsx). DEV-033: investigations under it and results to review (Lab.tsx).
import { useCallback, useEffect, useRef, useState } from 'react';
import { callNextToken, getTriage, listPatientVitals, type Reading, type TriageLine, type TriageView } from '../api/generated/amracare';
import { t, type Lang } from '../i18n';
import { DaySessions } from '../queue/DaySessions';
import { queueProblem, subscribeQueue } from '../queue/queue';
import { statusText } from './Triage';
import { LabToReview } from './Lab';
import { HomeTrend } from './HomeTrend';
import { RefillsToDecide } from '../refill/Refills';
import { PastVisits, UnsignedNotes, VisitNote } from './Notes';
import { FlagChips, ReadingTable, VitalsEntry } from './VitalsParts';
import { abnormal, ageSex, isCritical, vitalsProblem } from './vitals';

export function DoctorDesk({ lang, branchId, permissions }: { lang: Lang; branchId: string | null; permissions: readonly string[] }) {
  const canNote = permissions.includes('CONSULT_WRITE');
  const canRx = permissions.includes('PRESCRIPTION_WRITE');
  const canLab = permissions.includes('LAB_ORDER');
  const [changes, setChanges] = useState(0);
  return (
    <>
      {canNote && <UnsignedNotes key={branchId ?? ''} lang={lang} refresh={changes} />}
      {canLab && <LabToReview key={`lab-${branchId ?? ''}`} lang={lang} refresh={changes} />}
      {canRx && <RefillsToDecide key={`rf-${branchId ?? ''}`} lang={lang} />}
      <DaySessions lang={lang} branchId={branchId} id="desk">
        {(s) => <Desk lang={lang} sessionKey={s.key} canVitals={permissions.includes('VITALS_WRITE')} canQueue={permissions.includes('QUEUE_MANAGE')}
          canNote={canNote} canRx={canRx} canLab={canLab} onNote={() => setChanges((n) => n + 1)} />}
      </DaySessions>
    </>
  );
}

function Desk({ lang, sessionKey, canVitals, canQueue, canNote, canRx, canLab, onNote }: {
  lang: Lang; sessionKey: string; canVitals: boolean; canQueue: boolean; canNote: boolean; canRx: boolean; canLab: boolean; onNote: () => void;
}) {
  const [view, setView] = useState<TriageView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const version = useRef(-1);
  const load = useCallback(() => {
    getTriage({ sessionKey }).then((r) => { const v = r.data as TriageView; version.current = v.queueVersion; setView(v); setError(null); })
      .catch((e) => setError(vitalsProblem(e, lang)));
  }, [sessionKey, lang]);
  useEffect(() => {
    load();
    const h = setInterval(load, 15_000);
    const sub = canQueue ? subscribeQueue(sessionKey, (v) => { if (v !== version.current) load(); }) : null;
    return () => { clearInterval(h); sub?.stop(); };
  }, [load, sessionKey, canQueue]);

  const next = async () => {
    if (!view) return;
    setBusy(true); setError(null);
    try { await callNextToken({ sessionKey, version: view.queueVersion }); } catch (e) { setError(queueProblem(e, lang)); }
    finally { setBusy(false); load(); onNote(); }
  };

  if (!view) return error ? <p role="alert" className="notice">{error}</p> : <p role="status" className="muted">{t('loading', lang)}</p>;
  const current = view.lines.find((l) => l.status === 'CALLED');
  const waiting = view.lines.filter((l) => l.status === 'WAITING');
  return (
    <section className="panel" aria-labelledby="desk-now-h">
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="now-serving">
        <h3 id="desk-now-h" className="plain">{t('withDoctor', lang)}</h3>
        {current ? <Current key={current.tokenId} lang={lang} line={current} canVitals={canVitals} canNote={canNote} canRx={canRx} canLab={canLab} onChange={load} onNote={onNote} /> : <p className="muted">{t('nobodyWithDoctor', lang)}</p>}
        {canQueue && <div className="actions">
          <button type="button" className="btn primary" disabled={busy || (!current && waiting.length === 0)} onClick={() => void next()}>{t('callNext', lang)}</button>
        </div>}
      </div>
      <h4 id="desk-wait-h">{t('waitingLine', lang)} ({waiting.length})</h4>
      {waiting.length === 0 && <p className="muted">{t('waitingEmpty', lang)}</p>}
      <ol className="results" aria-labelledby="desk-wait-h">
        {waiting.map((l) => {
          const critical = abnormal(l.latest).some((f) => isCritical(f.level));
          return (
            <li key={l.tokenId} className={critical ? 'attention' : undefined}>
              <span className="mono token">{l.number}</span> <strong>{l.patientName}</strong>
              <span className="muted small"> · {ageSex(l, lang)} · {statusText(l, lang)}</span>
              {critical && <span className="pill warn">{t('needsAttention', lang)}</span>}
              <br /><FlagChips lang={lang} reading={l.latest} />
            </li>
          );
        })}
      </ol>
      <p className="muted small">{t('rangesNote', lang)}</p>
    </section>
  );
}

function Current({ lang, line, canVitals, canNote, canRx, canLab, onChange, onNote }: {
  lang: Lang; line: TriageLine; canVitals: boolean; canNote: boolean; canRx: boolean; canLab: boolean; onChange: () => void; onNote: () => void;
}) {
  const [history, setHistory] = useState<Reading[] | null>(null);
  const [entering, setEntering] = useState(false);
  useEffect(() => {
    listPatientVitals(line.patientId, { limit: 6 }).then((r) => setHistory(r.data as Reading[])).catch(() => setHistory([]));
  }, [line.patientId, line.latest?.id]);
  const earlier = (history ?? []).filter((r) => r.id !== line.latest?.id && !r.voidedAt).slice(0, 5);
  return (
    <div className="stack">
      <p><span className="token-big mono">{line.number}</span> <strong>{line.patientName}</strong> · {line.patientNumber} · {ageSex(line, lang)}</p>
      <p className={line.allergies.length ? 'notice' : 'muted small'}>
        {line.allergies.length ? `${t('allergiesLabel', lang)}: ${line.allergies.join(', ')}` : t('noAllergies', lang)}
      </p>
      {line.latest ? <ReadingTable lang={lang} reading={line.latest} canVoid={canVitals} onVoided={onChange} /> : <p className="muted">{t('noVitals', lang)}</p>}
      {canVitals && (entering
        ? <VitalsEntry lang={lang} patientId={line.patientId} tokenId={line.tokenId} name={line.patientName}
            onCancel={() => setEntering(false)} onSaved={() => { setEntering(false); onChange(); }} />
        : <div className="actions"><button type="button" className="btn" onClick={() => setEntering(true)}>{t('recordVitals', lang)}</button></div>)}
      {earlier.length > 0 && (
        <details className="more">
          <summary>{t('vitalsHistory', lang)} ({earlier.length})</summary>
          {earlier.map((r) => <div key={r.id} className="stack"><FlagChips lang={lang} reading={r} /><ReadingTable lang={lang} reading={r} canVoid={false} /></div>)}
        </details>
      )}
      <HomeTrend lang={lang} patientId={line.patientId} />
      <VisitNote lang={lang} tokenId={line.tokenId} canWrite={canNote} canPrescribe={canRx} canOrderLab={canLab} onChange={onNote} />
      <PastVisits lang={lang} patientId={line.patientId} />
    </div>
  );
}
