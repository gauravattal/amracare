// DEV-048 Settings → AmraCare support access (owner only, SUPPORT_GRANT; the server checks again; handbook 9ae).
// The owner lets AmraCare support see the hospital for a few hours to fix a problem: writes why, picks how long and
// whether support may look patients up, and reads the one-time code to support on the phone. The owner sees every
// thing support looked at and can end the access at any time.
import { useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  createSupportGrant, listSupportGrants, revokeSupportGrant, supportGrantActivity,
  type SupportActivity, type SupportGrant, type SupportGrantCreated,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const HOURS = [1, 4, 8, 24, 72] as const;
type Scope = 'SYSTEM' | 'PATIENTS';

function problem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  if (x instanceof ApiProblem && x.code === 'support-grant-active') return t('sptActive', lang);
  return t('sptFailed', lang);
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

/** What support's actions are called for the owner. */
export function actionName(action: string, lang: Lang): string {
  const k = ({
    'support.session_started': 'sptActStarted', 'support.viewed_overview': 'sptActOverview', 'support.viewed_messages': 'sptActMessages',
    'support.viewed_activity': 'sptActActivity', 'support.viewed_patients': 'sptActPatients',
  } as Record<string, Key>)[action];
  return k ? t(k, lang) : action;
}

export function SupportAccess({ lang }: { lang: Lang }) {
  const [list, setList] = useState<SupportGrant[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<SupportGrantCreated | null>(null);
  const reload = () => listSupportGrants().then((r) => setList(r.data as SupportGrant[])).catch((e) => setError(problem(e, lang)));
  useEffect(() => { void reload(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  const active = list?.some((g) => g.state === 'ACTIVE') ?? false;
  return (
    <section aria-labelledby="support-h">
      <h2 id="support-h">{t('sptTitle', lang)}</h2>
      <p className="muted">{t('sptLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {list && !active && <NewForm lang={lang} onCreated={(c) => { setCreated(c); void reload(); }} />}
      {created && created.grant.state === 'ACTIVE' && list?.find((g) => g.id === created.grant.id)?.state === 'ACTIVE' && <Code lang={lang} created={created} />}
      {list && list.length === 0 && <p className="muted">{t('sptNone', lang)}</p>}
      <ul className="results" aria-label={t('sptTitle', lang)}>
        {list?.map((g) => <Row key={g.id} lang={lang} g={g} onRevoked={() => void reload()} />)}
      </ul>
    </section>
  );
}

function NewForm({ lang, onCreated }: { lang: Lang; onCreated: (c: SupportGrantCreated) => void }) {
  const [reason, setReason] = useState('');
  const [hours, setHours] = useState<number>(4);
  const [scope, setScope] = useState<Scope>('SYSTEM');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (reason.trim().length < 5) { setErr(t('sptErrReason', lang)); return; }
    setBusy(true); setErr(null);
    try { onCreated((await createSupportGrant({ reason: reason.trim(), hours, scope })).data as SupportGrantCreated); setReason(''); }
    catch (ex) { setErr(problem(ex, lang)); }
    finally { setBusy(false); }
  };
  return (
    <form className="mini-form" noValidate aria-label={t('sptGive', lang)} onSubmit={(e) => void submit(e)}>
      <div className="field">
        <label htmlFor={`${id}-r`}>{t('sptReason', lang)}</label>
        <input id={`${id}-r`} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} lang={lang} />
      </div>
      <div className="field">
        <label htmlFor={`${id}-h`}>{t('sptHours', lang)}</label>
        <select id={`${id}-h`} value={hours} onChange={(e) => setHours(Number(e.target.value))}>
          {HOURS.map((h) => <option key={h} value={h}>{fill(t(h === 1 ? 'sptHour' : 'sptHoursN', lang), { n: String(h) })}</option>)}
        </select>
      </div>
      <fieldset className="choices">
        <legend>{t('sptScope', lang)}</legend>
        {(['SYSTEM', 'PATIENTS'] as const).map((s) => (
          <label key={s} className="choice">
            <input type="radio" name={`${id}-scope`} value={s} checked={scope === s} onChange={() => setScope(s)} />
            <span>{t(s === 'SYSTEM' ? 'sptScopeSystem' : 'sptScopePatients', lang)}<br />
              <span className="muted small">{t(s === 'SYSTEM' ? 'sptScopeSystemHint' : 'sptScopePatientsHint', lang)}</span></span>
          </label>
        ))}
      </fieldset>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn primary" disabled={busy}>{t('sptGive', lang)}</button></div>
    </form>
  );
}

function Code({ lang, created }: { lang: Lang; created: SupportGrantCreated }) {
  const id = useId();
  return (
    <div className="panel new-link" role="region" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`} className="plain">{t('sptCodeTitle', lang)}</h3>
      <p className="notice">{fill(t('sptCodeOnce', lang), { until: when(created.grant.endsAt, lang) })}</p>
      <div className="field">
        <label htmlFor={id}>{t('sptCode', lang)}</label>
        <input id={id} readOnly value={created.code} onFocus={(e) => e.target.select()} className="mono big-code" />
      </div>
    </div>
  );
}

function Row({ lang, g, onRevoked }: { lang: Lang; g: SupportGrant; onRevoked: () => void }) {
  const [confirm, setConfirm] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [seen, setSeen] = useState<SupportActivity[] | null>(null);
  const state = g.state === 'ACTIVE'
    ? fill(t(g.claimedName ? 'sptInUse' : 'sptWaiting', lang), { until: when(g.endsAt, lang), who: g.claimedName ?? '' })
    : g.state === 'REVOKED' ? t('sptEnded', lang) : t('sptExpired', lang);
  return (
    <li className="stack-gap">
      <div className="row-between">
        <span>
          <strong>{g.reason}</strong>
          <span className="muted small"> · {t(g.scope === 'PATIENTS' ? 'sptScopePatients' : 'sptScopeSystem', lang)} · {state}</span>
        </span>
        <span className="actions">
          {g.claimedName && !seen && (
            <button type="button" className="btn ghost" onClick={() => void supportGrantActivity(g.id).then((r) => setSeen(r.data as SupportActivity[])).catch((e) => setErr(problem(e, lang)))}>
              {t('sptShowActivity', lang)}<span className="sr-only"> {g.reason}</span></button>)}
          {g.state === 'ACTIVE' && !confirm && (
            <button type="button" className="btn ghost" onClick={() => setConfirm(true)}>{t('sptEnd', lang)}<span className="sr-only"> {g.reason}</span></button>)}
          {g.state === 'ACTIVE' && confirm && <>
            <button type="button" className="btn primary" onClick={() => void revokeSupportGrant(g.id).then(onRevoked).catch((e) => setErr(problem(e, lang)))}>
              {t('sptEndConfirm', lang)}<span className="sr-only"> {g.reason}</span></button>
            <button type="button" className="btn ghost" onClick={() => setConfirm(false)}>{t('cancel', lang)}</button>
          </>}
        </span>
      </div>
      {err && <p role="alert" className="notice">{err}</p>}
      {seen && (
        <table className="support-table small" aria-label={fill(t('sptActivityOf', lang), { reason: g.reason })}>
          <thead><tr><th scope="col">{t('sptWhen', lang)}</th><th scope="col">{t('sptWho', lang)}</th><th scope="col">{t('sptWhat', lang)}</th></tr></thead>
          <tbody>
            {seen.length === 0 && <tr><td colSpan={3} className="muted">{t('sptNothingYet', lang)}</td></tr>}
            {seen.map((a, i) => (
              <tr key={i}>
                <td>{when(a.at, lang)}</td><td>{a.engineer}</td>
                <td>{actionName(a.action, lang)}{typeof a.details.query === 'string' && <> — “{a.details.query}”</>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </li>
  );
}
