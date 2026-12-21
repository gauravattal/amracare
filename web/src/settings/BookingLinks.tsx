// DEV-047 Settings → Booking links: a public link for the branch chosen at the top, for patients without the app
// (share it on WhatsApp, a poster or Google Maps). Shown once: only its hash is kept. SETTINGS_MANAGE; the server
// checks again (handbook 9ad).
import { useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import { createBookingLink, listBookingLinks, revokeBookingLink, type BookingLink, type BookingLinkCreated } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';

function problem(x: unknown, lang: Lang) {
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  return t('bkFailed', lang);
}

export function BookingLinks({ lang, branchName }: { lang: Lang; branchName: string }) {
  const [list, setList] = useState<BookingLink[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<BookingLinkCreated | null>(null);
  const reload = () => listBookingLinks().then((r) => setList(r.data as BookingLink[])).catch((e) => setError(problem(e, lang)));
  useEffect(() => { void reload(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <section aria-labelledby="booking-links-h">
      <h2 id="booking-links-h">{t('bkTitle', lang)}</h2>
      <p className="muted">{t('bkLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      <NewForm lang={lang} branchName={branchName} onCreated={(c) => { setCreated(c); void reload(); }} />
      {created && <Created lang={lang} created={created} />}
      {list && list.length === 0 && <p className="muted">{t('bkNone', lang)}</p>}
      <ul className="results" aria-label={t('bkTitle', lang)}>
        {list?.map((l) => <Row key={l.id} lang={lang} l={l} onRevoked={() => void reload()} />)}
      </ul>
    </section>
  );
}

function NewForm({ lang, branchName, onCreated }: { lang: Lang; branchName: string; onCreated: (c: BookingLinkCreated) => void }) {
  const [name, setName] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim()) { setErr(t('bkErrName', lang)); return; }
    setBusy(true); setErr(null);
    try { onCreated((await createBookingLink({ name: name.trim() })).data as BookingLinkCreated); setName(''); }
    catch (ex) { setErr(problem(ex, lang)); }
    finally { setBusy(false); }
  };
  return (
    <form className="mini-form" noValidate aria-label={t('bkCreate', lang)} onSubmit={(e) => void submit(e)}>
      {branchName && <p className="muted small">{fill(t('displayForBranch', lang), { branch: branchName })}</p>}
      <div className="field">
        <label htmlFor={id}>{t('bkName', lang)}</label>
        <input id={id} value={name} onChange={(e) => setName(e.target.value)} maxLength={80} lang={lang} />
      </div>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn primary" disabled={busy}>{t('bkCreate', lang)}</button></div>
    </form>
  );
}

function Created({ lang, created }: { lang: Lang; created: BookingLinkCreated }) {
  const [copied, setCopied] = useState(false);
  const id = useId();
  return (
    <div className="panel new-link" role="region" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`} className="plain">{created.link.name}</h3>
      <p className="notice">{t('bkOnce', lang)}</p>
      <div className="field">
        <label htmlFor={id}>{t('bkLink', lang)}</label>
        <input id={id} readOnly value={created.url} onFocus={(e) => e.target.select()} className="mono" />
      </div>
      <div className="actions">
        <button type="button" className="btn" onClick={() => void navigator.clipboard?.writeText(created.url).then(() => setCopied(true)).catch(() => undefined)}>
          {t('copyLink', lang)}</button>
        <a className="btn ghost" href={created.url} target="_blank" rel="noopener noreferrer">{t('openLink', lang)}</a>
        {copied && <span role="status" className="success">{t('copied', lang)}</span>}
      </div>
    </div>
  );
}

function Row({ lang, l, onRevoked }: { lang: Lang; l: BookingLink; onRevoked: () => void }) {
  const [confirm, setConfirm] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const when = (iso: string) => new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });
  return (
    <li className="row-between">
      <span>
        <strong>{l.name}</strong>
        <span className="muted small"> · {l.revokedAt ? t('linkStopped', lang) : l.lastSeenAt ? fill(t('bkLastOpened', lang), { when: when(l.lastSeenAt) }) : t('bkNeverOpened', lang)}</span>
      </span>
      {!l.revokedAt && (
        <span className="actions">
          {!confirm && <button type="button" className="btn ghost" onClick={() => setConfirm(true)}>{t('stopLink', lang)}<span className="sr-only"> {l.name}</span></button>}
          {confirm && <>
            <button type="button" className="btn primary" onClick={() => void revokeBookingLink(l.id).then(onRevoked).catch((e) => setErr(problem(e, lang)))}>
              {t('stopLinkConfirm', lang)}<span className="sr-only"> {l.name}</span></button>
            <button type="button" className="btn ghost" onClick={() => setConfirm(false)}>{t('cancel', lang)}</button>
          </>}
          {err && <span role="alert" className="notice">{err}</span>}
        </span>
      )}
    </li>
  );
}
