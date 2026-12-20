// DEV-043 EC-57: patient details changed on an offline counter and here as well. A supervisor (PATIENT_MERGE) keeps
// the record's value or uses the counter's; a patient registered offline who may already exist is noted (merge on
// Reception if it is the same person). Money and stock are never merged.
import { useCallback, useEffect, useId, useState } from 'react';
import { listSyncConflicts, resolveSyncConflict, type Conflict } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const FIELD: Record<string, Key> = { fullName: 'ofName', sex: 'ofSex', phone: 'ofPhone', locality: 'ofLocality', preferredLanguage: 'ofLanguage' };

export function SyncConflicts({ lang }: { lang: Lang }) {
  const [list, setList] = useState<Conflict[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(async () => setList((await listSyncConflicts()).data as Conflict[]), []);
  useEffect(() => { void load().catch(() => setList([])); }, [load]);
  if (!list || list.length === 0) return null;
  const decide = async (c: Conflict, choice: 'KEEP' | 'USE_DEVICE' | 'NOTED') => {
    setError(null);
    try { setList((await resolveSyncConflict(c.id, { choice })).data as Conflict[]); } catch { setError(t('errGeneric', lang)); }
  };
  return (
    <section className="stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('ofConflicts', lang)}</h2>
      <p className="muted">{t('ofConflictsLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      <ul className="results" aria-label={t('ofConflicts', lang)}>
        {list.map((c) => <li key={c.id} className="stack">
          <span><strong>{c.patientName}</strong> · {c.patientNumber} · {c.deviceName} · {c.doneByName}</span>
          {c.kind === 'FIELD'
            ? <span>{fill(t('ofConflictField', lang), { field: t(FIELD[c.field ?? ''] ?? 'ofName', lang), here: c.serverValue ?? '—', there: c.deviceValue ?? '—' })}</span>
            : <span>{t('ofConflictDuplicate', lang)} {c.detail}</span>}
          <div className="actions">
            {c.kind === 'FIELD' ? <>
              <button type="button" className="btn" onClick={() => void decide(c, 'KEEP')}>{fill(t('ofKeep', lang), { value: c.serverValue ?? '—' })}</button>
              <button type="button" className="btn ghost" onClick={() => void decide(c, 'USE_DEVICE')}>{fill(t('ofUseDevice', lang), { value: c.deviceValue ?? '—' })}</button>
            </> : <button type="button" className="btn" onClick={() => void decide(c, 'NOTED')}>{t('ofNoted', lang)}</button>}
          </div>
        </li>)}
      </ul>
    </section>
  );
}
