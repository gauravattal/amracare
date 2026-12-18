// DEV-030 visit notes on the OPD / Doctor desk (handbook 9m). VisitNote: start the visit for a token (care time = now),
// write the six fields, save drafts, sign; a signed note is shown read-only with its care and signing times (EC-21),
// and changing it means signing an amendment with a reason. Every version stays listed. PastVisits: the patient's
// earlier visits. UnsignedNotes: visits at the branch still waiting for a signature (oldest first).
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  getEncounter, getEncounterByToken, listPatientEncounters, listUnsignedEncounters, saveNote, startEncounter,
  type Encounter, type EncounterSummary,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { LabPanel } from './Lab';
import { RxPanel } from './Prescription';
import { formOf, isBlank, isSigned, lateText, NOTE_FIELDS, noteProblem, sameText, stateText, textOf, visitLine, whenText, type NoteForm } from './notes';

export function VisitNote({ lang, tokenId, encounterId, canWrite, canPrescribe = false, canOrderLab = false, onChange }: {
  lang: Lang; tokenId?: string; encounterId?: string; canWrite: boolean; canPrescribe?: boolean; canOrderLab?: boolean; onChange?: () => void;
}) {
  const [enc, setEnc] = useState<Encounter | null | undefined>(undefined);   // undefined: loading; null: not started
  const [form, setForm] = useState<NoteForm>(formOf());
  const [amending, setAmending] = useState(false);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const id = useId();

  const show = useCallback((e: Encounter) => { setEnc(e); setForm(formOf(e.current?.text)); setReason(''); setAmending(false); }, []);
  const load = useCallback(() => {
    const req = encounterId ? getEncounter(encounterId) : tokenId ? getEncounterByToken(tokenId) : null;
    if (!req) { setEnc(null); return; }
    req.then((r) => show(r.data as Encounter))
      .catch((e) => { if (e instanceof ApiProblem && e.status === 404) setEnc(null); else { setEnc(null); setError(noteProblem(e, lang)); } });
  }, [encounterId, tokenId, lang, show]);
  useEffect(load, [load]);

  const start = async () => {
    if (!tokenId) return;
    setBusy(true); setError(null);
    try { show((await startEncounter({ tokenId })).data as Encounter); onChange?.(); } catch (e) { setError(noteProblem(e, lang)); }
    finally { setBusy(false); }
  };
  const save = async (sign: boolean) => {
    if (!enc) return;
    if (isBlank(form)) { setError(t('errNoteEmpty', lang)); return; }
    if (enc.reasonNeeded && !reason.trim()) { setError(t('errReasonRequired', lang)); return; }
    if (amending && sameText(enc.current?.text, form)) { setError(t('errNoteUnchanged', lang)); return; }
    setBusy(true); setError(null);
    try {
      const r = await saveNote(enc.id, { text: textOf(form), sign, reason: reason.trim() || undefined, baseVersion: enc.current?.version ?? 0 });
      show(r.data as Encounter); onChange?.();
    } catch (e) {
      setError(noteProblem(e, lang));
      if (e instanceof ApiProblem && e.code === 'note-changed') load();
    } finally { setBusy(false); }
  };

  if (enc === undefined) return <p role="status" className="muted">{t('loading', lang)}</p>;
  if (enc === null) {
    return (
      <section className="note panel" aria-label={t('nVisitNote', lang)}>
        {error && <p role="alert" className="notice">{error}</p>}
        {canWrite && tokenId
          ? <div className="actions"><button type="button" className="btn primary" disabled={busy} onClick={() => void start()}>{t('nStart', lang)}</button></div>
          : <p className="muted">{t('nNotStarted', lang)}</p>}
      </section>
    );
  }
  const signed = isSigned(enc.state);
  const editing = canWrite && (!signed || amending);
  const late = lateText(enc.careStartedAt, enc.signed?.writtenAt, lang);
  const submit = (e: FormEvent) => { e.preventDefault(); void save(true); };
  return (
    <section className="note panel" aria-labelledby={`${id}-h`}>
      <h4 id={`${id}-h`} className="plain">{t('nVisitNote', lang)} <span className={`pill${signed ? '' : ' warn'}`}>{stateText(enc.state, lang)}</span></h4>
      <p className="note-times small">
        <span>{t('nCareTime', lang)}: <strong>{whenText(enc.careStartedAt, lang)}</strong></span>
        {enc.signed && <span> · {t('nSignedAt', lang)}: <strong>{whenText(enc.signed.writtenAt, lang)}</strong> {fill(t('nBy', lang), { name: enc.signed.writtenByName })}</span>}
        {late && <span className="pill warn">{late}</span>}
      </p>
      {error && <p role="alert" className="notice">{error}</p>}
      {editing ? (
        <form className="note-form" noValidate onSubmit={submit} aria-label={t('nVisitNote', lang)}>
          {NOTE_FIELDS.map(([k, label]) => (
            <div className="field" key={k}>
              <label htmlFor={`${id}-${k}`}>{t(label, lang)}</label>
              <textarea id={`${id}-${k}`} rows={k === 'chiefComplaint' || k === 'followUp' ? 1 : 3} maxLength={4000} lang={lang}
                value={form[k]} onChange={(e) => setForm({ ...form, [k]: e.target.value })} />
            </div>
          ))}
          {enc.reasonNeeded && (
            <div className="field">
              <label htmlFor={`${id}-reason`}>{t('nReason', lang)}</label>
              <input id={`${id}-reason`} value={reason} maxLength={500} lang={lang} onChange={(e) => setReason(e.target.value)} aria-describedby={`${id}-reason-hint`} />
              <p id={`${id}-reason-hint`} className="muted small">{t(signed ? 'nReasonAmend' : 'nReasonLate', lang)}</p>
            </div>
          )}
          <p className="muted small">{t('nSignConfirm', lang)}</p>
          <div className="actions">
            <button type="submit" className="btn primary" disabled={busy}>{t(signed ? 'nSignAmend' : 'nSign', lang)}</button>
            {!signed && <button type="button" className="btn" disabled={busy} onClick={() => void save(false)}>{t('nSaveDraft', lang)}</button>}
            {amending && <button type="button" className="btn ghost" onClick={() => show(enc)}>{t('cancel', lang)}</button>}
          </div>
        </form>
      ) : (
        <>
          <NoteView lang={lang} enc={enc} />
          {canWrite && signed && <div className="actions"><button type="button" className="btn" onClick={() => { setAmending(true); setError(null); }}>{t('nAmend', lang)}</button></div>}
        </>
      )}
      {enc.versions.length > 0 && (
        <details className="more">
          <summary>{t('nVersions', lang)} ({enc.versions.length})</summary>
          <ol className="note-versions">
            {enc.versions.map((v) => (
              <li key={v.version}>
                <strong>{fill(t('nVersion', lang), { n: v.version })}</strong> <span className="pill">{t(v.status === 'SIGNED' ? 'nsSigned' : 'nsDraft', lang)}</span>
                <span className="muted small"> {whenText(v.writtenAt, lang)} · {v.writtenByName}</span>
                {v.reason && <span className="small"> · {t('nReason', lang)}: {v.reason}</span>}
                {v.text.diagnosis && <span className="small"> · {t('nDiagnosis', lang)}: {v.text.diagnosis}</span>}
              </li>
            ))}
          </ol>
        </details>
      )}
      <RxPanel key={enc.id} lang={lang} encounterId={enc.id} canWrite={canPrescribe} />
      <LabPanel key={`lab-${enc.id}`} lang={lang} encounterId={enc.id} canOrder={canOrderLab} />
    </section>
  );
}

function NoteView({ lang, enc }: { lang: Lang; enc: Encounter }) {
  const shown = enc.signed ?? enc.current;
  if (!shown) return <p className="muted">{t('nNotStarted', lang)}</p>;
  return (
    <dl className="note-view">
      {NOTE_FIELDS.filter(([k]) => shown.text[k]).map(([k, label]) => (
        <div key={k}><dt>{t(label, lang)}</dt><dd lang={lang}>{shown.text[k]}</dd></div>
      ))}
    </dl>
  );
}

export function PastVisits({ lang, patientId, exceptId }: { lang: Lang; patientId: string; exceptId?: string }) {
  const [visits, setVisits] = useState<EncounterSummary[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  useEffect(() => {
    listPatientEncounters(patientId, { limit: 6 }).then((r) => setVisits(r.data as EncounterSummary[])).catch(() => setVisits([]));
  }, [patientId, exceptId]);
  const list = (visits ?? []).filter((v) => v.id !== exceptId).slice(0, 5);
  if (visits === null) return null;
  return (
    <details className="more">
      <summary>{t('nPastVisits', lang)} ({list.length})</summary>
      {list.length === 0 ? <p className="muted">{t('nNoPastVisits', lang)}</p> : (
        <ul className="results">
          {list.map((v) => (
            <li key={v.id} className="stack">
              <div className="row-between">
                <span>{visitLine(v, lang)} <span className="pill">{stateText(v.state, lang)}</span></span>
                <button type="button" className="btn ghost" aria-expanded={open === v.id} onClick={() => setOpen(open === v.id ? null : v.id)}>
                  {t(open === v.id ? 'nClose' : 'nOpen', lang)}
                </button>
              </div>
              {open === v.id && <VisitNote lang={lang} encounterId={v.id} canWrite={false} />}
            </li>
          ))}
        </ul>
      )}
    </details>
  );
}

/** EC-21: visits at the working branch still waiting for a signature, so late notes are not forgotten. */
export function UnsignedNotes({ lang, refresh }: { lang: Lang; refresh?: number }) {
  const [rows, setRows] = useState<EncounterSummary[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const load = useCallback(() => {
    listUnsignedEncounters().then((r) => setRows(r.data as EncounterSummary[])).catch(() => setRows([]));
  }, []);
  useEffect(load, [load, refresh]);
  if (rows === null) return null;
  return (
    <details className="more unsigned">
      <summary>{t('nUnsigned', lang)} ({rows.length})</summary>
      {rows.length === 0 ? <p className="muted">{t('nUnsignedNone', lang)}</p> : (
        <ul className="results">
          {rows.map((v) => (
            <li key={v.id} className="stack">
              <div className="row-between">
                <span><strong>{v.patientName}</strong> · {v.patientNumber}<span className="muted small"> · {whenText(v.careStartedAt, lang)} · {v.doctorName}</span>
                  <span className="pill warn">{stateText(v.state, lang)}</span></span>
                <button type="button" className="btn ghost" aria-expanded={open === v.id} onClick={() => setOpen(open === v.id ? null : v.id)}>
                  {t(open === v.id ? 'nClose' : 'nOpen', lang)}
                </button>
              </div>
              {open === v.id && <VisitNote lang={lang} encounterId={v.id} canWrite onChange={() => { setOpen(null); load(); }} />}
            </li>
          ))}
        </ul>
      )}
    </details>
  );
}
