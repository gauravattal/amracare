// DEV-029 Triage (VITALS_WRITE: nurse, doctor): pick a session, see its patients (with the doctor, waiting in order,
// missed turns) and record vitals for each; flags show at once and on the doctor's desk. Reloads every 20 s.
import { useCallback, useEffect, useState } from 'react';
import { getTriage, type Reading, type TriageLine, type TriageView } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { DaySessions } from '../queue/DaySessions';
import { FlagChips, ReadingTable, VitalsEntry } from './VitalsParts';
import { ageSex, vitalsProblem } from './vitals';

export function Triage({ lang, branchId }: { lang: Lang; branchId: string | null }) {
  return (
    <DaySessions lang={lang} branchId={branchId} id="triage">
      {(s) => <TriageSession lang={lang} sessionKey={s.key} />}
    </DaySessions>
  );
}

export function statusText(l: TriageLine, lang: Lang): string {
  if (l.status === 'CALLED') return t('withDoctor', lang);
  if (l.status === 'SKIPPED') return t('missedTurnTag', lang);
  return fill(t('aheadCount', lang), { n: l.ahead ?? 0 });
}

function TriageSession({ lang, sessionKey }: { lang: Lang; sessionKey: string }) {
  const [view, setView] = useState<TriageView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const load = useCallback(() => {
    getTriage({ sessionKey }).then((r) => { setView(r.data as TriageView); setError(null); }).catch((e) => setError(vitalsProblem(e, lang)));
  }, [sessionKey, lang]);
  useEffect(() => { load(); const h = setInterval(load, 20_000); return () => clearInterval(h); }, [load]);

  if (!view) return error ? <p role="alert" className="notice">{error}</p> : <p role="status" className="muted">{t('loading', lang)}</p>;
  return (
    <section className="panel" aria-labelledby="tri-h">
      <h3 id="tri-h" className="plain">{view.session.doctorName}</h3>
      <p className="muted small">{t('rangesNote', lang)}</p>
      {notice && <p role="status" className="success">{notice}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {view.lines.length === 0 && <p className="muted">{t('waitingEmpty', lang)}</p>}
      <ul className="results" aria-label={t('waitingLine', lang)}>
        {view.lines.map((l) => (
          <li key={l.tokenId} className="stack">
            <div className="row-between">
              <span>
                <span className="mono token">{l.number}</span> <strong>{l.patientName}</strong> · {l.patientNumber}
                <span className="muted small"> · {ageSex(l, lang)} · {statusText(l, lang)}</span>
                <br /><FlagChips lang={lang} reading={l.latest} />
              </span>
              <button type="button" className="btn" aria-expanded={open === l.tokenId} onClick={() => setOpen(open === l.tokenId ? null : l.tokenId)}>
                {t('recordVitals', lang)}<span className="sr-only"> {l.patientName}</span>
              </button>
            </div>
            {open === l.tokenId && (
              <>
                {l.latest && <ReadingTable lang={lang} reading={l.latest} canVoid onVoided={() => load()} />}
                <VitalsEntry lang={lang} patientId={l.patientId} tokenId={l.tokenId} name={l.patientName}
                  onCancel={() => setOpen(null)}
                  onSaved={(r: Reading) => { setOpen(null); setNotice(fill(t('vitalsSaved', lang), { name: l.patientName })); load(); void r; }} />
              </>
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}
