// DEV-024 Settings → Patient self-registration QR (SETTINGS_MANAGE; handbook 9ai, 10.1 point 35). A link for the
// branch chosen at the top, shown once as a QR with its address, and a poster to print for the desk or the gate.
// The patient's form itself is a plain page that works on any phone. The server checks the permission again.
import { useEffect, useId, useState, type FormEvent } from 'react';
import QRCode from 'qrcode';
import { ApiProblem } from '../api/client';
import { createSelfRegLink, listSelfRegLinks, revokeSelfRegLink, type SelfRegLink, type SelfRegLinkCreated } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';

function problem(x: unknown, lang: Lang) {
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  return t('srFailed', lang);
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

/** The QR as an SVG data address (drawn in the browser; nothing is sent anywhere). */
export async function qrImage(url: string): Promise<string> {
  const svg = await QRCode.toString(url, { type: 'svg', errorCorrectionLevel: 'M', margin: 2 });
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
}

export function SelfRegLinks({ lang, branchName }: { lang: Lang; branchName: string }) {
  const [list, setList] = useState<SelfRegLink[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<SelfRegLinkCreated | null>(null);
  const reload = () => listSelfRegLinks().then((r) => setList(r.data as SelfRegLink[])).catch((e) => setError(problem(e, lang)));
  useEffect(() => { void reload(); }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <section aria-labelledby="selfreg-h">
      <h2 id="selfreg-h">{t('srTitle', lang)}</h2>
      <p className="muted">{t('srLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      <NewForm lang={lang} branchName={branchName} onCreated={(c) => { setCreated(c); void reload(); }} />
      {created && <Poster lang={lang} created={created} branchName={branchName} />}
      {list && list.length === 0 && <p className="muted">{t('srNone', lang)}</p>}
      <ul className="results" aria-label={t('srTitle', lang)}>
        {list?.map((l) => <Row key={l.id} lang={lang} l={l} onRevoked={() => void reload()} when={when} />)}
      </ul>
    </section>
  );
}

function NewForm({ lang, branchName, onCreated }: { lang: Lang; branchName: string; onCreated: (c: SelfRegLinkCreated) => void }) {
  const [name, setName] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim()) { setErr(t('srErrName', lang)); return; }
    setBusy(true); setErr(null);
    try { onCreated((await createSelfRegLink({ name: name.trim() })).data as SelfRegLinkCreated); setName(''); }
    catch (ex) { setErr(problem(ex, lang)); }
    finally { setBusy(false); }
  };
  return (
    <form className="mini-form" noValidate aria-label={t('srCreate', lang)} onSubmit={(e) => void submit(e)}>
      {branchName && <p className="muted small">{fill(t('displayForBranch', lang), { branch: branchName })}</p>}
      <div className="field">
        <label htmlFor={id}>{t('srName', lang)}</label>
        <input id={id} value={name} onChange={(e) => setName(e.target.value)} maxLength={80} lang={lang} />
      </div>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn primary" disabled={busy}>{t('srCreate', lang)}</button></div>
    </form>
  );
}

function Poster({ lang, created, branchName }: { lang: Lang; created: SelfRegLinkCreated; branchName: string }) {
  const [img, setImg] = useState<string | null>(null);
  const id = useId();
  useEffect(() => { void qrImage(created.url).then(setImg); }, [created.url]);
  const print = () => {
    document.body.classList.add('printing-poster');
    window.print();
    setTimeout(() => document.body.classList.remove('printing-poster'), 500);
  };
  return (
    <div className="panel new-link" role="region" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`} className="plain">{created.link.name}</h3>
      <p className="notice">{t('srOnce', lang)}</p>
      <div className="poster">
        <p className="poster-title" lang="mr">रुग्ण नोंदणी · स्कॅन करा</p>
        <p className="poster-sub">Scan to register · पंजीकरण के लिए स्कैन करें</p>
        {img && <img src={img} alt={fill(t('srQrAlt', lang), { branch: branchName })} className="poster-qr" width={280} height={280} />}
        <p className="poster-branch">{branchName}</p>
        <p className="poster-url mono">{created.url}</p>
      </div>
      <div className="field">
        <label htmlFor={id}>{t('srLink', lang)}</label>
        <input id={id} readOnly value={created.url} onFocus={(e) => e.target.select()} className="mono" />
      </div>
      <div className="actions">
        <button type="button" className="btn primary" onClick={print}>{t('srPrint', lang)}</button>
        <a className="btn ghost" href={created.url} target="_blank" rel="noopener noreferrer">{t('openLink', lang)}</a>
      </div>
    </div>
  );
}

function Row({ lang, l, onRevoked, when }: { lang: Lang; l: SelfRegLink; onRevoked: () => void; when: (iso: string, lang: Lang) => string }) {
  const [confirm, setConfirm] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  return (
    <li className="row-between">
      <span>
        <strong>{l.name}</strong>
        <span className="muted small"> · {l.revokedAt ? t('linkStopped', lang) : l.lastSeenAt ? fill(t('bkLastOpened', lang), { when: when(l.lastSeenAt, lang) }) : t('bkNeverOpened', lang)}
          {' · '}{fill(t('srRegistrations', lang), { n: String(l.registrations) })}</span>
      </span>
      {!l.revokedAt && (
        <span className="actions">
          {!confirm && <button type="button" className="btn ghost" onClick={() => setConfirm(true)}>{t('stopLink', lang)}<span className="sr-only"> {l.name}</span></button>}
          {confirm && <>
            <button type="button" className="btn primary" onClick={() => void revokeSelfRegLink(l.id).then(onRevoked).catch((e) => setErr(problem(e, lang)))}>
              {t('stopLinkConfirm', lang)}<span className="sr-only"> {l.name}</span></button>
            <button type="button" className="btn ghost" onClick={() => setConfirm(false)}>{t('cancel', lang)}</button>
          </>}
          {err && <span role="alert" className="notice">{err}</span>}
        </span>
      )}
    </li>
  );
}
