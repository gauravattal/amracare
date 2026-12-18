// DEV-028 Settings → Waiting-room displays: create a secret link for a TV (for the branch chosen at the top), copy it
// (shown once: only its hash is kept), see when each TV last loaded, and stop a link. SETTINGS_MANAGE; the server
// checks again (handbook 9k).
import { useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import { createDisplay, listDisplays, revokeDisplay, type Display, type DisplayCreated, type DisplayLanguage } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const LANGS: readonly [DisplayLanguage, Key][] = [['en', 'langEnglish'], ['mr', 'langMarathi'], ['hi', 'langHindi']];

export function Displays({ lang, branchName }: { lang: Lang; branchName: string }) {
  const [list, setList] = useState<Display[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<DisplayCreated | null>(null);
  const reload = () => listDisplays().then((r) => setList(r.data as Display[])).catch((e) => setError(problem(e, lang)));
  useEffect(() => { void reload(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <section aria-labelledby="displays-h">
      <h2 id="displays-h">{t('displaysTitle', lang)}</h2>
      <p className="muted">{t('displaysLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      <NewDisplayForm lang={lang} branchName={branchName} onCreated={(c) => { setCreated(c); void reload(); }} />
      {created && <NewLink lang={lang} created={created} />}
      {list && list.length === 0 && <p className="muted">{t('noDisplays', lang)}</p>}
      <ul className="results" aria-label={t('displaysTitle', lang)}>
        {list?.map((d) => <DisplayRow key={d.id} lang={lang} d={d} onRevoked={() => void reload()} />)}
      </ul>
    </section>
  );
}

function NewDisplayForm({ lang, branchName, onCreated }: { lang: Lang; branchName: string; onCreated: (c: DisplayCreated) => void }) {
  const [name, setName] = useState('');
  const [language, setLanguage] = useState<DisplayLanguage>(lang);
  const [announce, setAnnounce] = useState(true);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const nameId = useId(), langId = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim()) { setErr(t('errDisplayName', lang)); return; }
    setBusy(true); setErr(null);
    try {
      const r = await createDisplay({ name: name.trim(), language, announce });
      onCreated(r.data as DisplayCreated);
      setName('');
    } catch (ex) {
      setErr(problem(ex, lang));
    } finally {
      setBusy(false);
    }
  };
  return (
    <form className="mini-form" noValidate aria-label={t('displayCreate', lang)} onSubmit={(e) => void submit(e)}>
      {branchName && <p className="muted small">{fill(t('displayForBranch', lang), { branch: branchName })}</p>}
      <div className="field">
        <label htmlFor={nameId}>{t('displayName', lang)}</label>
        <input id={nameId} value={name} onChange={(e) => setName(e.target.value)} maxLength={80} lang={lang} />
      </div>
      <div className="field">
        <label htmlFor={langId}>{t('displayLanguage', lang)}</label>
        <select id={langId} value={language} onChange={(e) => setLanguage(e.target.value as DisplayLanguage)}>
          {LANGS.map(([v, k]) => <option key={v} value={v}>{t(k, lang)}</option>)}
        </select>
      </div>
      <label className="choice"><input type="checkbox" checked={announce} onChange={(e) => setAnnounce(e.target.checked)} /> {t('displayAnnounce', lang)}</label>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn primary" disabled={busy}>{t('displayCreate', lang)}</button></div>
    </form>
  );
}

function NewLink({ lang, created }: { lang: Lang; created: DisplayCreated }) {
  const url = `${window.location.origin}/display/${created.code}`;
  const [copied, setCopied] = useState(false);
  const id = useId();
  return (
    <div className="panel new-link" role="region" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`} className="plain">{created.display.name}</h3>
      <p className="notice">{t('displayLinkOnce', lang)}</p>
      <div className="field">
        <label htmlFor={id}>{t('displayLink', lang)}</label>
        <input id={id} readOnly value={url} onFocus={(e) => e.target.select()} className="mono" />
      </div>
      <div className="actions">
        <button type="button" className="btn" onClick={() => void navigator.clipboard?.writeText(url).then(() => setCopied(true)).catch(() => undefined)}>
          {t('copyLink', lang)}</button>
        <a className="btn ghost" href={url} target="_blank" rel="noopener noreferrer">{t('openLink', lang)}</a>
        {copied && <span role="status" className="success">{t('copied', lang)}</span>}
      </div>
    </div>
  );
}

function DisplayRow({ lang, d, onRevoked }: { lang: Lang; d: Display; onRevoked: () => void }) {
  const [confirm, setConfirm] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const when = (iso: string) => new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });
  const langLabel = t(LANGS.find(([v]) => v === d.language)![1], lang);
  return (
    <li className="row-between">
      <span>
        <strong>{d.name}</strong> · {d.facilityName} · {langLabel}
        <span className="muted small"> · {d.revokedAt ? t('linkStopped', lang) : d.lastSeenAt ? fill(t('lastSeen', lang), { when: when(d.lastSeenAt) }) : t('neverSeen', lang)}</span>
      </span>
      {!d.revokedAt && (
        <span className="actions">
          {!confirm && <button type="button" className="btn ghost" onClick={() => setConfirm(true)}>{t('stopLink', lang)}<span className="sr-only"> {d.name}</span></button>}
          {confirm && (
            <>
              <button type="button" className="btn primary" onClick={() => void revokeDisplay(d.id).then(onRevoked).catch((e) => setErr(problem(e, lang)))}>
                {t('stopLinkConfirm', lang)}<span className="sr-only"> {d.name}</span></button>
              <button type="button" className="btn ghost" onClick={() => setConfirm(false)}>{t('cancel', lang)}</button>
            </>
          )}
          {err && <span role="alert" className="notice">{err}</span>}
        </span>
      )}
    </li>
  );
}

function problem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem && e.status === 403) return t('errDenied', lang);
  return t('errGeneric', lang);
}
