// DEV-048 /ops → Support console for AmraCare support (OPS_MANAGE; the server checks again; handbook 9ae).
// The engineer types the code a hospital's owner read out; that binds the access to them alone. Then, read-only and
// only until the owner's time runs out or the owner ends it: the hospital's set-up and counts, message problems,
// recent actions (without people or details), and patient lookup when the owner allowed it. Every view is written
// into the hospital's own audit log, which its owner sees.
import { Fragment, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  claimSupportCode, listSupportSessions, supportActivity, supportMessages, supportOverview, supportPatients,
  type SupportAuditLine, type SupportMessages, type SupportOverview, type SupportPatient, type SupportSession,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { LoginDeletions } from './LoginDeletions';

function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = {
    'support-code-wrong': 'sptErrCode', 'support-code-used': 'sptErrUsed', 'support-ended': 'sptErrEnded',
    'support-not-yours': 'sptErrNotYours', 'support-scope': 'sptErrScope', 'support-query': 'sptErrQuery',
  };
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  return t('sptFailed', lang);
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

export function SupportConsole({ lang }: { lang: Lang }) {
  const [sessions, setSessions] = useState<SupportSession[] | null>(null);
  const [open, setOpen] = useState<SupportSession | null>(null);
  const [error, setError] = useState<string | null>(null);
  const reload = () => listSupportSessions().then((r) => setSessions(r.data as SupportSession[])).catch((e) => setError(problem(e, lang)));
  useEffect(() => { void reload(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  if (open) return <Hospital lang={lang} s={open} onBack={() => { setOpen(null); void reload(); }} />;
  return (
    <section aria-labelledby="console-h">
      <h2 id="console-h">{t('sptConsole', lang)}</h2>
      <p className="muted">{t('sptConsoleLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      <ClaimForm lang={lang} onClaimed={(s) => { setOpen(s); void reload(); }} />
      <h3>{t('sptYourAccess', lang)}</h3>
      {sessions && sessions.length === 0 && <p className="muted">{t('sptNoSessions', lang)}</p>}
      <ul className="results" aria-label={t('sptYourAccess', lang)}>
        {sessions?.map((s) => (
          <li key={s.grantId} className="row-between">
            <span><strong>{s.hospital}</strong><span className="muted small"> · {s.reason} · {fill(t('sptUntil', lang), { until: when(s.endsAt, lang) })}</span></span>
            <button type="button" className="btn" onClick={() => setOpen(s)}>{t('sptOpen', lang)}<span className="sr-only"> {s.hospital}</span></button>
          </li>
        ))}
      </ul>
      <LoginDeletions lang={lang} />
    </section>
  );
}

function ClaimForm({ lang, onClaimed }: { lang: Lang; onClaimed: (s: SupportSession) => void }) {
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (code.replace(/[^A-Za-z0-9]/g, '').length !== 12) { setErr(t('sptErrCode', lang)); return; }
    setBusy(true); setErr(null);
    try { onClaimed((await claimSupportCode({ code })).data as SupportSession); setCode(''); }
    catch (ex) { setErr(problem(ex, lang)); }
    finally { setBusy(false); }
  };
  return (
    <form className="mini-form" noValidate aria-label={t('sptEnterCode', lang)} onSubmit={(e) => void submit(e)}>
      <div className="field">
        <label htmlFor={id}>{t('sptCodeFromOwner', lang)}</label>
        <input id={id} value={code} onChange={(e) => setCode(e.target.value)} maxLength={20} autoComplete="off" className="mono" />
      </div>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn primary" disabled={busy}>{t('sptEnterCode', lang)}</button></div>
    </form>
  );
}

type Tab = 'overview' | 'messages' | 'activity' | 'patients';

function Hospital({ lang, s, onBack }: { lang: Lang; s: SupportSession; onBack: () => void }) {
  const [tab, setTab] = useState<Tab>('overview');
  const [ended, setEnded] = useState<string | null>(null);
  const tabs: Tab[] = s.scope === 'PATIENTS' ? ['overview', 'messages', 'activity', 'patients'] : ['overview', 'messages', 'activity'];
  const label: Record<Tab, Key> = { overview: 'sptTabOverview', messages: 'sptTabMessages', activity: 'sptTabActivity', patients: 'sptTabPatients' };
  return (
    <section aria-labelledby="hospital-h">
      <p><button type="button" className="btn ghost" onClick={onBack}>{t('sptBack', lang)}</button></p>
      <h2 id="hospital-h">{s.hospital}</h2>
      <p className="muted">{s.reason} · {fill(t('sptUntil', lang), { until: when(s.endsAt, lang) })}</p>
      <p className="notice">{t('sptLoggedNote', lang)}</p>
      {ended ? <p role="alert" className="notice">{ended}</p> : <>
        <nav aria-label={t('sptViews', lang)} className="actions">
          {tabs.map((x) => <button key={x} type="button" className={x === tab ? 'btn primary' : 'btn ghost'} aria-pressed={x === tab} onClick={() => setTab(x)}>{t(label[x], lang)}</button>)}
        </nav>
        {tab === 'overview' && <Overview lang={lang} id={s.grantId} onEnded={setEnded} />}
        {tab === 'messages' && <Messages lang={lang} id={s.grantId} onEnded={setEnded} />}
        {tab === 'activity' && <Activity lang={lang} id={s.grantId} onEnded={setEnded} />}
        {tab === 'patients' && <Patients lang={lang} id={s.grantId} onEnded={setEnded} />}
      </>}
    </section>
  );
}

/** Loads one view; when the access has ended, the whole hospital view closes. */
function useView<T>(load: () => Promise<{ data: unknown }>, lang: Lang, onEnded: (m: string) => void) {
  const [data, setData] = useState<T | null>(null);
  const [err, setErr] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    load().then((r) => { if (live) setData(r.data as T); }).catch((e) => {
      if (!live) return;
      if (e instanceof ApiProblem && (e.code === 'support-ended' || e.code === 'support-not-yours')) onEnded(problem(e, lang)); else setErr(problem(e, lang));
    });
    return () => { live = false; };
  }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  return { data, err };
}

const SETTING: Record<string, Key> = {
  messagesWithoutApp: 'sptSetFallback', registeredDevicesRequired: 'sptSetDevices', privacyOfficerSet: 'sptSetOfficer',
  privacyNoticeVersion: 'sptSetNotice', bookingLinksLive: 'sptSetBooking', waitingRoomDisplaysLive: 'sptSetDisplays',
};

function Overview({ lang, id, onEnded }: { lang: Lang; id: string; onEnded: (m: string) => void }) {
  const { data, err } = useView<SupportOverview>(() => supportOverview(id), lang, onEnded);
  if (err) return <p role="alert" className="notice">{err}</p>;
  if (!data) return <p className="muted">{t('loading', lang)}</p>;
  return (
    <div className="stack-gap">
      <dl className="support-facts" aria-label={t('sptTabOverview', lang)}>
        <dt>{t('sptBranches', lang)}</dt><dd>{data.branches.join(', ')}</dd>
        <dt>{t('sptPatients', lang)}</dt><dd>{data.patients}</dd>
        <dt>{t('sptTokensToday', lang)}</dt><dd>{data.tokensToday}</dd>
        <dt>{t('sptAppointments7', lang)}</dt><dd>{data.appointmentsNext7Days}</dd>
        <dt>{t('sptBills7', lang)}</dt><dd>{data.billsLast7Days}</dd>
        <dt>{t('sptDevices', lang)}</dt><dd>{data.devices.map((d) => `${d.name}: ${d.count}`).join(', ') || '—'}</dd>
        <dt>{t('sptSeries', lang)}</dt><dd>{data.numberSeries.map((d) => `${d.name}: ${d.count}`).join(', ') || '—'}</dd>
        {Object.entries(data.settings).map(([k, v]) => <Fragment key={k}><dt>{SETTING[k] ? t(SETTING[k], lang) : k}</dt><dd>{v}</dd></Fragment>)}
      </dl>
    </div>
  );
}

function Messages({ lang, id, onEnded }: { lang: Lang; id: string; onEnded: (m: string) => void }) {
  const { data, err } = useView<SupportMessages>(() => supportMessages(id), lang, onEnded);
  if (err) return <p role="alert" className="notice">{err}</p>;
  if (!data) return <p className="muted">{t('loading', lang)}</p>;
  return (
    <div className="stack-gap">
      <p>{data.byStatus.map((c) => `${c.name}: ${c.count}`).join(' · ') || t('sptNoMessages', lang)}</p>
      <table className="support-table small">
        <caption>{t('sptFailures', lang)}</caption>
        <thead><tr><th scope="col">{t('sptWhen', lang)}</th><th scope="col">{t('sptTemplate', lang)}</th><th scope="col">{t('sptStatus', lang)}</th><th scope="col">{t('sptError', lang)}</th><th scope="col">{t('sptPhoneEnd', lang)}</th></tr></thead>
        <tbody>
          {data.recentFailures.length === 0 && <tr><td colSpan={5} className="muted">{t('sptNoFailures', lang)}</td></tr>}
          {data.recentFailures.map((f, i) => <tr key={i}><td>{when(f.at, lang)}</td><td className="mono">{f.template}</td><td>{f.status}{f.channel ? ` (${f.channel})` : ''}</td><td>{f.error ?? '—'}</td><td className="mono">{f.phoneEnd}</td></tr>)}
        </tbody>
      </table>
    </div>
  );
}

function Activity({ lang, id, onEnded }: { lang: Lang; id: string; onEnded: (m: string) => void }) {
  const { data, err } = useView<SupportAuditLine[]>(() => supportActivity(id), lang, onEnded);
  if (err) return <p role="alert" className="notice">{err}</p>;
  if (!data) return <p className="muted">{t('loading', lang)}</p>;
  return (
    <table className="support-table small">
      <caption>{t('sptActivity2Days', lang)}</caption>
      <thead><tr><th scope="col">{t('sptWhen', lang)}</th><th scope="col">{t('sptWhat', lang)}</th><th scope="col">{t('sptOn', lang)}</th><th scope="col">{t('sptRole', lang)}</th></tr></thead>
      <tbody>
        {data.length === 0 && <tr><td colSpan={4} className="muted">{t('sptNothingYet', lang)}</td></tr>}
        {data.map((a, i) => <tr key={i}><td>{when(a.at, lang)}</td><td className="mono">{a.action}</td><td>{a.entityType}</td><td>{a.actorRoles.join(', ')}</td></tr>)}
      </tbody>
    </table>
  );
}

function Patients({ lang, id, onEnded }: { lang: Lang; id: string; onEnded: (m: string) => void }) {
  const [q, setQ] = useState('');
  const [found, setFound] = useState<SupportPatient[] | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const fid = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (q.trim().length < 3) { setErr(t('sptErrQuery', lang)); return; }
    setErr(null);
    try { setFound((await supportPatients(id, { q: q.trim() })).data as SupportPatient[]); }
    catch (ex) {
      if (ex instanceof ApiProblem && (ex.code === 'support-ended' || ex.code === 'support-not-yours')) onEnded(problem(ex, lang)); else setErr(problem(ex, lang));
    }
  };
  return (
    <div className="stack-gap">
      <form className="mini-form" role="search" noValidate aria-label={t('sptFindPatient', lang)} onSubmit={(e) => void submit(e)}>
        <div className="field">
          <label htmlFor={fid}>{t('sptFindLabel', lang)}</label>
          <input id={fid} value={q} onChange={(e) => setQ(e.target.value)} maxLength={80} />
        </div>
        <p className="muted small">{t('sptFindNote', lang)}</p>
        {err && <p role="alert" className="notice">{err}</p>}
        <div className="actions"><button type="submit" className="btn">{t('sptFindPatient', lang)}</button></div>
      </form>
      {found && (
        <table className="support-table small">
          <caption>{fill(t('sptFound', lang), { n: String(found.length) })}</caption>
          <thead><tr><th scope="col">{t('sptNumber', lang)}</th><th scope="col">{t('sptName', lang)}</th><th scope="col">{t('sptAgeSex', lang)}</th><th scope="col">{t('sptLang', lang)}</th><th scope="col">{t('sptHasPhone', lang)}</th></tr></thead>
          <tbody>
            {found.map((p) => <tr key={p.id}><td className="mono">{p.number}{p.merged ? ` (${t('sptMerged', lang)})` : ''}</td><td>{p.fullName}</td><td>{p.ageYears ?? '—'} / {p.sex}</td><td>{p.preferredLanguage}</td><td>{p.hasPhone ? t('sptYes', lang) : t('sptNo', lang)}</td></tr>)}
          </tbody>
        </table>
      )}
    </div>
  );
}
