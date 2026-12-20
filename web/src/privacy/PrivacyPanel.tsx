// DEV-045 (handbook 9ac): a patient's privacy at the desk. Give the notice (printed in the patient's language) and
// record consent to care; offers only on an explicit yes (the box starts unticked); withdraw or give service
// messages and offers; record a data-rights request or grievance (due in 90 days).
import { useEffect, useId, useState } from 'react';
import { apiBlob, ApiProblem } from '../api/client';
import {
  changePatientConsent, getPatientPrivacy, newDataRequest, recordPatientConsent, type PatientPrivacy,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { due, KIND_KEY, KINDS, PURPOSE_KEY, STATE_KEY, type Kind } from './privacy';

type By = 'SELF' | 'GUARDIAN' | 'NOMINEE';
const LANGS = ['en', 'mr', 'hi'] as const;
const LANG_KEY = { en: 'langEn', mr: 'langMr', hi: 'langHi' } as const;

export async function openNotice(lang: string) {
  const blob = await apiBlob(`/api/privacy/notice/${lang}/page`);
  const href = URL.createObjectURL(new Blob([blob], { type: 'text/html' }));
  const w = window.open(href, '_blank');
  if (w) w.addEventListener('load', () => w.print(), { once: true });
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
}

export function privacyProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    const map: Record<string, Parameters<typeof t>[0]> = {
      'no-notice': 'pvErrNoNotice', 'given-by-name': 'pvErrByName', 'care-consent': 'pvErrCare', 'identity-not-checked': 'pvErrIdentity',
      'request-decided': 'pvErrDecided', 'notice-placeholders': 'pvErrPlaceholders', 'privacy-settings-missing': 'pvErrSettings',
    };
    if (x.code && map[x.code]) return t(map[x.code], lang);
    if (x.status === 403) return t('errForbidden', lang);
  }
  return t('pvErrFailed', lang);
}

export function PrivacyPanel({ lang, patientId, preferred, canChange }: {
  lang: Lang; patientId: string; preferred?: string | null; canChange: boolean;
}) {
  const id = useId();
  const [pv, setPv] = useState<PatientPrivacy | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [noticeLang, setNoticeLang] = useState<string>(LANGS.includes(preferred as never) ? (preferred as string) : 'mr');
  const [by, setBy] = useState<By>('SELF');
  const [byName, setByName] = useState('');
  const [offers, setOffers] = useState(false);
  const [asking, setAsking] = useState(false);

  useEffect(() => {
    let live = true;
    getPatientPrivacy(patientId).then((r) => { if (live) setPv(r.data as PatientPrivacy); }).catch((e) => { if (live) setError(privacyProblem(e, lang)); });
    return () => { live = false; };
  }, [patientId, lang]);

  const act = async (f: () => Promise<{ data: unknown }>, done: string) => {
    setError(null); setNote(null);
    try { setPv((await f()).data as PatientPrivacy); setNote(done); }
    catch (e) { setError(privacyProblem(e, lang)); }
  };
  const giver = { givenBy: by, givenByName: by === 'SELF' ? undefined : byName.trim() || undefined };

  if (!pv) return <section className="panel" aria-labelledby={`${id}-h`}><h3 id={`${id}-h`}>{t('pvTitle', lang)}</h3>{error && <p role="alert" className="notice">{error}</p>}</section>;
  const care = pv.consents.find((c) => c.purpose === 'CARE');
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`}>{t('pvTitle', lang)}</h3>
      {pv.restricted && <p className="notice">{fill(t('pvErased', lang), { date: pv.eraseAfter ?? '' })}</p>}
      {pv.noticeVersion == null ? <p className="notice">{t('pvNoNoticeYet', lang)}</p>
        : pv.noticeGiven ? <p>{fill(t('pvNoticeGiven', lang), { lang: t(LANG_KEY[(care?.noticeLang ?? 'en') as 'en'], lang), version: care?.noticeVersion ?? '' })}</p>
          : <p className="notice">{t('pvNoticeNotGiven', lang)}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {note && <p role="status" className="notice ok">{note}</p>}

      {canChange && pv.noticeVersion != null && !pv.restricted && (
        <fieldset className="stack-gap">
          <legend>{t('pvGiveNotice', lang)}</legend>
          <label htmlFor={`${id}-l`}>{t('pvNoticeLanguage', lang)}</label>
          <select id={`${id}-l`} value={noticeLang} onChange={(e) => setNoticeLang(e.target.value)}>
            {LANGS.map((l) => <option key={l} value={l}>{t(LANG_KEY[l], lang)}</option>)}
          </select>
          <p><button type="button" className="btn ghost" onClick={() => void openNotice(noticeLang).catch((e) => setError(privacyProblem(e, lang)))}>{t('pvPrintNotice', lang)}</button></p>
          <label htmlFor={`${id}-b`}>{t('pvGivenBy', lang)}</label>
          <select id={`${id}-b`} value={by} onChange={(e) => setBy(e.target.value as By)}>
            <option value="SELF">{t('pvBySelf', lang)}</option><option value="GUARDIAN">{t('pvByGuardian', lang)}</option><option value="NOMINEE">{t('pvByNominee', lang)}</option>
          </select>
          {by !== 'SELF' && <><label htmlFor={`${id}-n`}>{t('pvByName', lang)}</label><input id={`${id}-n`} value={byName} onChange={(e) => setByName(e.target.value)} /></>}
          <label className="check"><input type="checkbox" checked={offers} onChange={(e) => setOffers(e.target.checked)} /> {t('pvOffersYes', lang)}</label>
          <p><button type="button" className="btn primary" onClick={() => void act(() => recordPatientConsent(patientId, { noticeLang: noticeLang as 'en', offers, ...giver }), t('pvConsentSaved', lang))}>
            {t('pvRecordConsent', lang)}</button></p>
        </fieldset>
      )}

      <table className="dash-table">
        <caption className="sr-only">{t('pvConsents', lang)}</caption>
        <thead><tr><th scope="col">{t('pvPurpose', lang)}</th><th scope="col">{t('pvState', lang)}</th><th scope="col"><span className="sr-only">{t('pvChange', lang)}</span></th></tr></thead>
        <tbody>{pv.consents.map((c) => (
          <tr key={c.purpose}>
            <th scope="row">{t(PURPOSE_KEY[c.purpose as 'CARE'], lang)}</th>
            <td>{t(STATE_KEY[c.state] ?? 'pvStateNone', lang)}{c.at ? ` · ${new Date(c.at).toLocaleDateString('en-IN')}` : ''}</td>
            <td>{canChange && c.purpose !== 'CARE' && !pv.restricted && (c.state === 'WITHDRAWN' || c.state === 'NONE'
              ? <button type="button" className="btn ghost" disabled={pv.noticeVersion == null}
                  onClick={() => void act(() => changePatientConsent(patientId, { purpose: c.purpose, action: 'GIVEN', noticeLang: noticeLang as 'en', ...giver }), t('pvConsentSaved', lang))}>
                  {fill(t('pvGiveFor', lang), { purpose: t(PURPOSE_KEY[c.purpose as 'CARE'], lang) })}</button>
              : <button type="button" className="btn ghost"
                  onClick={() => void act(() => changePatientConsent(patientId, { purpose: c.purpose, action: 'WITHDRAWN', ...giver }), t('pvWithdrawn', lang))}>
                  {fill(t('pvWithdrawFor', lang), { purpose: t(PURPOSE_KEY[c.purpose as 'CARE'], lang) })}</button>)}</td>
          </tr>))}
        </tbody>
      </table>
      <p className="muted">{t('pvCareNote', lang)}</p>

      <h4>{t('pvRequests', lang)}</h4>
      {pv.requests.length === 0 ? <p className="muted">{t('pvNoRequests', lang)}</p> : (
        <ul className="plain">{pv.requests.map((r) => {
          const d = due(r.daysLeft, r.status);
          return <li key={r.id}>{t(KIND_KEY[r.kind as Kind], lang)}: {r.details} · <span className={d.urgent ? 'warn-text' : undefined}>{fill(t(d.key, lang), { n: d.n })}</span>
            {r.response && <> · {r.response}</>}</li>;
        })}</ul>)}
      {canChange && (asking
        ? <RequestForm lang={lang} onCancel={() => setAsking(false)} onSave={async (body) => {
            setError(null);
            try {
              await newDataRequest(patientId, body);
              setPv((await getPatientPrivacy(patientId)).data as PatientPrivacy);
              setAsking(false); setNote(t('pvRequestSaved', lang));
            } catch (e) { setError(privacyProblem(e, lang)); }
          }} />
        : <p><button type="button" className="btn" onClick={() => setAsking(true)}>{t('pvNewRequest', lang)}</button></p>)}
      {pv.officerName && <p className="muted">{fill(t('pvOfficer', lang), { name: pv.officerName, phone: pv.officerPhone ?? '', email: pv.officerEmail ?? '' })}</p>}
    </section>
  );
}

function RequestForm({ lang, onCancel, onSave }: {
  lang: Lang; onCancel: () => void;
  onSave: (b: { kind: Kind; details: string; madeBy: By; madeByName?: string; identityCheck?: string }) => Promise<void>;
}) {
  const id = useId();
  const [kind, setKind] = useState<Kind>('ACCESS');
  const [details, setDetails] = useState('');
  const [by, setBy] = useState<By>('SELF');
  const [byName, setByName] = useState('');
  const [identity, setIdentity] = useState('');
  const [err, setErr] = useState<string | null>(null);
  return (
    <fieldset className="stack-gap">
      <legend>{t('pvNewRequest', lang)}</legend>
      <label htmlFor={`${id}-k`}>{t('pvKind', lang)}</label>
      <select id={`${id}-k`} value={kind} onChange={(e) => setKind(e.target.value as Kind)}>
        {KINDS.map((k) => <option key={k} value={k}>{t(KIND_KEY[k], lang)}</option>)}
      </select>
      <label htmlFor={`${id}-d`}>{t('pvDetails', lang)}</label>
      <textarea id={`${id}-d`} rows={3} value={details} onChange={(e) => setDetails(e.target.value)} />
      <label htmlFor={`${id}-b`}>{t('pvMadeBy', lang)}</label>
      <select id={`${id}-b`} value={by} onChange={(e) => setBy(e.target.value as By)}>
        <option value="SELF">{t('pvBySelf', lang)}</option><option value="GUARDIAN">{t('pvByGuardian', lang)}</option><option value="NOMINEE">{t('pvByNominee', lang)}</option>
      </select>
      {by !== 'SELF' && <><label htmlFor={`${id}-n`}>{t('pvByName', lang)}</label><input id={`${id}-n`} value={byName} onChange={(e) => setByName(e.target.value)} /></>}
      <label htmlFor={`${id}-i`}>{t('pvIdentity', lang)}</label>
      <input id={`${id}-i`} value={identity} onChange={(e) => setIdentity(e.target.value)} aria-describedby={`${id}-ih`} />
      <p id={`${id}-ih`} className="muted">{t('pvIdentityHint', lang)}</p>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions">
        <button type="button" className="btn primary" onClick={() => {
          if (!details.trim()) { setErr(t('pvErrDetails', lang)); return; }
          if (by !== 'SELF' && !byName.trim()) { setErr(t('pvErrByName', lang)); return; }
          void onSave({ kind, details: details.trim(), madeBy: by, madeByName: by === 'SELF' ? undefined : byName.trim(), identityCheck: identity.trim().length >= 3 ? identity.trim() : undefined });
        }}>{t('pvSaveRequest', lang)}</button>
        <button type="button" className="btn ghost" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </fieldset>
  );
}
