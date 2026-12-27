// DEV-095 /teleconsult "Teleconsultation" (CONSULT_WRITE; handbook 9bk), by the Telemedicine Practice Guidelines
// 2020. Start: find the patient, the mode, who started it, first consult or follow-up, how the patient was identified
// (what was checked), and consent (asked and recorded unless the patient started it). The doctor's name and
// registration go on the record by themselves. End: complaint, findings, advice, outcome, follow-up. Recent ones below.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  endTeleconsult, listTeleconsults, searchPatients, startTeleconsult,
  type PatientSummary, type Teleconsult, type TeleconsultEnd, type NewTeleconsult,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

type Mode = NewTeleconsult['mode']; type Init = NewTeleconsult['initiatedBy']; type Ident = NewTeleconsult['identity']; type Outcome = TeleconsultEnd['outcome'];
const MODES: Mode[] = ['VIDEO', 'AUDIO', 'TEXT'];
const INITS: Init[] = ['PATIENT', 'DOCTOR', 'CAREGIVER', 'HEALTH_WORKER'];
const IDENTS: Ident[] = ['KNOWN_PATIENT', 'NAME_AGE_ADDRESS', 'PHOTO_ID', 'CAREGIVER_VOUCHES'];
const OUTCOMES: Outcome[] = ['ADVICE_GIVEN', 'SEE_IN_PERSON', 'EMERGENCY_REFERRED', 'CALL_FAILED'];
const K: Record<string, Key> = {
  VIDEO: 'tcVideo', AUDIO: 'tcAudio', TEXT: 'tcText', PATIENT: 'tcByPatient', DOCTOR: 'tcByDoctor', CAREGIVER: 'tcByCaregiver', HEALTH_WORKER: 'tcByWorker',
  KNOWN_PATIENT: 'tcKnown', NAME_AGE_ADDRESS: 'tcNameAge', PHOTO_ID: 'tcPhotoId', CAREGIVER_VOUCHES: 'tcVouches',
  ADVICE_GIVEN: 'tcAdviceGiven', SEE_IN_PERSON: 'tcSeeInPerson', EMERGENCY_REFERRED: 'tcEmergency', CALL_FAILED: 'tcCallFailed',
};
function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = {
    'not-a-listed-doctor': 'tcErrDoctor', 'doctor-registration-missing': 'tcErrReg', 'consent-needed': 'tcErrConsent', 'identity-note-needed': 'tcErrIdentity',
    'caregiver-name-needed': 'tcErrCaregiver', 'teleconsult-ended': 'tcErrEnded', 'not-your-teleconsult': 'tcErrNotYours',
  };
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 400) return t('tcErrForm', lang);
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  return t('suFailed', lang);
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

export function TeleconsultScreen({ lang }: { lang: Lang }) {
  const [list, setList] = useState<Teleconsult[]>([]);
  const [active, setActive] = useState<Teleconsult | null>(null);
  const reload = useCallback(() => { listTeleconsults().then((r) => setList(r.data as Teleconsult[])).catch(() => setList([])); }, []);
  useEffect(() => { reload(); }, [reload]);
  return (
    <section aria-labelledby="tc-h" className="stack-gap">
      <h2 id="tc-h">{t('teleconsult', lang)}</h2>
      <p className="muted">{t('tcLead', lang)}</p>
      {active && !active.endedAt
        ? <EndForm lang={lang} tc={active} onDone={(x) => { setActive(x); reload(); }} />
        : <StartForm lang={lang} onStarted={(x) => { setActive(x); reload(); }} />}
      {active?.endedAt && <p role="status" className="success">{fill(t('tcSaved', lang), { name: active.patientName })}</p>}
      <section aria-labelledby="tc-r" className="stack-gap">
        <h3 id="tc-r">{t('tcRecent', lang)}</h3>
        {list.length === 0 && <p className="muted">{t('tcNone', lang)}</p>}
        <ul className="results" aria-label={t('tcRecent', lang)}>
          {list.map((x) => (
            <li key={x.id} className="stack">
              <span><strong>{x.patientName}</strong>{x.patientNumber && <span className="muted"> · {x.patientNumber}</span>} · {t(K[x.mode], lang)} · {when(x.startedAt, lang)}</span>
              <span className="muted small">{fill(t('tcLine', lang), { doctor: x.doctorName, reg: x.doctorRegistration, identity: t(K[x.identity], lang),
                consent: t(x.consent === 'EXPLICIT' ? 'tcConsentExplicit' : 'tcConsentImplied', lang) })}</span>
              {x.endedAt
                ? <span>{t(K[x.outcome ?? 'ADVICE_GIVEN'], lang)}: {x.advice}{x.minutes ? ` · ${fill(t('tcMinutes', lang), { n: String(x.minutes) })}` : ''}</span>
                : <span><button type="button" className="btn" onClick={() => setActive(x)}>{t('tcWriteRecord', lang)}<span className="sr-only"> {x.patientName}</span></button></span>}
            </li>
          ))}
        </ul>
      </section>
    </section>
  );
}

function StartForm({ lang, onStarted }: { lang: Lang; onStarted: (t: Teleconsult) => void }) {
  const id = useId();
  const [q, setQ] = useState('');
  const [found, setFound] = useState<PatientSummary[]>([]);
  const [patient, setPatient] = useState<PatientSummary | null>(null);
  const [mode, setMode] = useState<Mode>('VIDEO');
  const [init, setInit] = useState<Init>('PATIENT');
  const [first, setFirst] = useState(false);
  const [ident, setIdent] = useState<Ident>('KNOWN_PATIENT');
  const [identNote, setIdentNote] = useState('');
  const [consent, setConsent] = useState(false);
  const [consentNote, setConsentNote] = useState('');
  const [caregiver, setCaregiver] = useState('');
  const [error, setError] = useState<string | null>(null);
  const find = (e: FormEvent) => {
    e.preventDefault();
    if (q.trim().length < 2) return;
    searchPatients({ q: q.trim(), limit: 10 }).then((r) => setFound(r.data as PatientSummary[])).catch(() => setFound([]));
  };
  const start = (e: FormEvent) => {
    e.preventDefault();
    if (!patient) return;
    setError(null);
    startTeleconsult({ patientId: patient.id, mode, initiatedBy: init, firstConsult: first, identity: ident, identityNote: identNote, consentGiven: consent,
      consentNote, caregiverName: caregiver })
      .then((r) => onStarted(r.data as Teleconsult)).catch((x) => setError(problem(x, lang)));
  };
  const needCaregiver = init === 'CAREGIVER' || ident === 'CAREGIVER_VOUCHES';
  return (
    <section aria-labelledby={`${id}-h`} className="panel stack-gap">
      <h3 id={`${id}-h`}>{t('tcStart', lang)}</h3>
      {!patient ? (
        <>
          <form onSubmit={find} className="row-gap" aria-label={t('tcFind', lang)}>
            <label htmlFor={`${id}-q`}>{t('tcFind', lang)}</label>
            <input id={`${id}-q`} value={q} onChange={(e) => setQ(e.target.value)} />
            <button type="submit" className="btn">{t('tcSearch', lang)}</button>
          </form>
          <ul className="results" aria-label={t('tcFound', lang)}>
            {found.map((p) => (
              <li key={p.id} className="row-between">
                <span><strong>{p.fullName}</strong> · {p.number}{p.ageYears != null ? ` · ${p.ageYears} y` : ''}</span>
                <button type="button" className="btn" onClick={() => setPatient(p)}>{t('tcChoose', lang)}<span className="sr-only"> {p.fullName}</span></button>
              </li>
            ))}
          </ul>
        </>
      ) : (
        <form onSubmit={start} className="stack" aria-label={fill(t('tcStartFor', lang), { name: patient.fullName })}>
          <p><strong>{patient.fullName}</strong> · {patient.number} <button type="button" className="btn" onClick={() => setPatient(null)}>{t('tcChange', lang)}</button></p>
          {error && <p role="alert" className="notice">{error}</p>}
          <fieldset><legend>{t('tcMode', lang)}</legend>
            {MODES.map((m) => <label key={m} className="check"><input type="radio" name={`${id}-m`} checked={mode === m} onChange={() => setMode(m)} /> {t(K[m], lang)}</label>)}
          </fieldset>
          <label htmlFor={`${id}-i`}>{t('tcInitiated', lang)}</label>
          <select id={`${id}-i`} value={init} onChange={(e) => setInit(e.target.value as Init)}>{INITS.map((x) => <option key={x} value={x}>{t(K[x], lang)}</option>)}</select>
          <label className="check"><input type="checkbox" checked={first} onChange={(e) => setFirst(e.target.checked)} /> {t('tcFirst', lang)}</label>
          <label htmlFor={`${id}-id`}>{t('tcIdentity', lang)}</label>
          <select id={`${id}-id`} value={ident} onChange={(e) => setIdent(e.target.value as Ident)}>{IDENTS.map((x) => <option key={x} value={x}>{t(K[x], lang)}</option>)}</select>
          {ident !== 'KNOWN_PATIENT' && <>
            <label htmlFor={`${id}-in`}>{t('tcIdentityNote', lang)}</label>
            <input id={`${id}-in`} value={identNote} onChange={(e) => setIdentNote(e.target.value)} maxLength={200} required />
          </>}
          {needCaregiver && <>
            <label htmlFor={`${id}-cg`}>{t('tcCaregiver', lang)}</label>
            <input id={`${id}-cg`} value={caregiver} onChange={(e) => setCaregiver(e.target.value)} maxLength={120} required />
          </>}
          {init === 'PATIENT'
            ? <p className="muted small">{t('tcImpliedNote', lang)}</p>
            : <>
                <label className="check"><input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} /> {t('tcConsent', lang)}</label>
                <label htmlFor={`${id}-cn`}>{t('tcConsentNote', lang)}</label>
                <input id={`${id}-cn`} value={consentNote} onChange={(e) => setConsentNote(e.target.value)} maxLength={200} />
              </>}
          <p><button type="submit" className="btn primary">{t('tcStartButton', lang)}</button></p>
        </form>
      )}
    </section>
  );
}

function EndForm({ lang, tc, onDone }: { lang: Lang; tc: Teleconsult; onDone: (t: Teleconsult) => void }) {
  const id = useId();
  const [complaint, setComplaint] = useState('');
  const [findings, setFindings] = useState('');
  const [advice, setAdvice] = useState('');
  const [outcome, setOutcome] = useState<Outcome>('ADVICE_GIVEN');
  const [followUp, setFollowUp] = useState('');
  const [error, setError] = useState<string | null>(null);
  const end = (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    endTeleconsult(tc.id, { complaint, findings, advice, outcome, followUp }).then((r) => onDone(r.data as Teleconsult)).catch((x) => setError(problem(x, lang)));
  };
  return (
    <section aria-labelledby={`${id}-h`} className="panel stack-gap">
      <h3 id={`${id}-h`}>{fill(t('tcRecordFor', lang), { name: tc.patientName })}</h3>
      <p className="muted small">{fill(t('tcLine', lang), { doctor: tc.doctorName, reg: tc.doctorRegistration, identity: t(K[tc.identity], lang),
        consent: t(tc.consent === 'EXPLICIT' ? 'tcConsentExplicit' : 'tcConsentImplied', lang) })} · {t(K[tc.mode], lang)} · {when(tc.startedAt, lang)}</p>
      <form onSubmit={end} className="stack" aria-label={fill(t('tcRecordFor', lang), { name: tc.patientName })}>
        {error && <p role="alert" className="notice">{error}</p>}
        <label htmlFor={`${id}-c`}>{t('tcComplaint', lang)}</label>
        <textarea id={`${id}-c`} value={complaint} onChange={(e) => setComplaint(e.target.value)} maxLength={2000} rows={2} />
        <label htmlFor={`${id}-f`}>{t('tcFindings', lang)}</label>
        <textarea id={`${id}-f`} value={findings} onChange={(e) => setFindings(e.target.value)} maxLength={2000} rows={2} />
        <label htmlFor={`${id}-a`}>{t('tcAdvice', lang)}</label>
        <textarea id={`${id}-a`} value={advice} onChange={(e) => setAdvice(e.target.value)} maxLength={4000} rows={3} required />
        <label htmlFor={`${id}-o`}>{t('tcOutcome', lang)}</label>
        <select id={`${id}-o`} value={outcome} onChange={(e) => setOutcome(e.target.value as Outcome)}>{OUTCOMES.map((x) => <option key={x} value={x}>{t(K[x], lang)}</option>)}</select>
        <label htmlFor={`${id}-u`}>{t('tcFollowUp', lang)}</label>
        <input id={`${id}-u`} value={followUp} onChange={(e) => setFollowUp(e.target.value)} maxLength={200} />
        <p><button type="submit" className="btn primary">{t('tcEnd', lang)}</button></p>
      </form>
    </section>
  );
}
