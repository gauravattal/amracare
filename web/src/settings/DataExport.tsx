// DEV-049 Settings → Export patient data (owners only, DATA_EXPORT; the server checks again; handbook 9af).
// First the mobile that gets an alert for every export (moving it alerts the old and new numbers). Then an export:
// which branch, whether mobile numbers go too, and why. The alert goes out at once; the watermarked file can be
// downloaded once, within 15 minutes, by the owner who asked. The list shows every export with who, why and rows.
import { useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem, apiBlob } from '../api/client';
import {
  createExport, getExportSettings, listExports, saveExportSettings,
  type DataExport as Export, type ExportSettings,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, LANGS, LANG_NAMES, type Key, type Lang } from '../i18n';

interface BranchRef { id: string; name: string }

function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = {
    'bad-phone': 'dxErrPhone', 'export-alert-missing': 'dxErrAlert', 'export-limit': 'dxErrLimit', 'export-reason': 'dxErrReason',
    'export-expired': 'dxErrExpired', 'export-downloaded': 'dxErrDownloaded', 'export-not-yours': 'dxErrNotYours',
  };
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 400 && x.problem.fields?.reason) return t('dxErrReason', lang);
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  return t('dxFailed', lang);
}
const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

/** Saves the file through the browser: the server sends it once only. */
export async function downloadExport(e: Pick<Export, 'id' | 'ref'>): Promise<void> {
  const blob = await apiBlob(`/api/exports/${e.id}/file`);
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = `amracare-patients-${e.ref}.csv`;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

export function DataExport({ lang, branches }: { lang: Lang; branches: readonly BranchRef[] }) {
  const [settings, setSettings] = useState<ExportSettings | null>(null);
  const [list, setList] = useState<Export[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [made, setMade] = useState<Export | null>(null);
  const reload = () => listExports().then((r) => setList(r.data as Export[])).catch((e) => setError(problem(e, lang)));
  useEffect(() => {
    getExportSettings().then((r) => setSettings(r.data as ExportSettings)).catch((e) => setError(problem(e, lang)));
    void reload();
  }, []);   // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <section aria-labelledby="export-h">
      <h2 id="export-h">{t('dxTitle', lang)}</h2>
      <p className="muted">{t('dxLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {settings && <AlertForm lang={lang} s={settings} onSaved={setSettings} />}
      {settings?.configured && <NewExportForm lang={lang} branches={branches} onMade={(e) => { setMade(e); void reload(); }} />}
      {made && made.state === 'READY' && <Ready lang={lang} e={made} onDone={() => { setMade(null); void reload(); }} />}
      <h3>{t('dxPast', lang)}</h3>
      {list && list.length === 0 && <p className="muted">{t('dxNone', lang)}</p>}
      {list && list.length > 0 && (
        <table className="support-table small">
          <caption className="sr-only">{t('dxPast', lang)}</caption>
          <thead><tr>
            <th scope="col">{t('dxRef', lang)}</th><th scope="col">{t('dxWhenWho', lang)}</th><th scope="col">{t('dxWhat', lang)}</th>
            <th scope="col">{t('dxReason', lang)}</th><th scope="col">{t('dxState', lang)}</th>
          </tr></thead>
          <tbody>
            {list.map((e) => (
              <tr key={e.id}>
                <td className="mono">{e.ref}</td>
                <td>{when(e.createdAt, lang)}<br /><span className="muted">{e.createdName}</span></td>
                <td>{e.branchName ?? t('dxAllBranches', lang)}{e.withContact ? `, ${t('dxWithMobiles', lang)}` : ''}</td>
                <td>{e.reason}</td>
                <td>{e.state === 'DOWNLOADED' ? fill(t('dxDownloaded', lang), { n: String(e.rowCount ?? 0), when: e.downloadedAt ? when(e.downloadedAt, lang) : '' })
                  : e.state === 'EXPIRED' ? t('dxExpired', lang) : t('dxReady', lang)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function AlertForm({ lang, s, onSaved }: { lang: Lang; s: ExportSettings; onSaved: (s: ExportSettings) => void }) {
  const [open, setOpen] = useState(!s.configured);
  const [name, setName] = useState(s.alertName ?? '');
  const [phone, setPhone] = useState(s.alertPhone?.replace(/^\+91/, '') ?? '');
  const [alertLang, setAlertLang] = useState<Lang>((s.alertLang as Lang | undefined) ?? lang);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim()) { setErr(t('dxErrName', lang)); return; }
    setBusy(true); setErr(null);
    try {
      const r = (await saveExportSettings({ alertName: name.trim(), alertPhone: phone, alertLang })).data as ExportSettings;
      onSaved(r); setOpen(false);
      setDone(s.configured && s.alertPhone !== r.alertPhone ? t('dxAlertMoved', lang) : t('saved', lang));
    } catch (ex) { setErr(problem(ex, lang)); }
    finally { setBusy(false); }
  };
  if (!open) return (
    <div className="row-between">
      <p>{fill(t('dxAlertsTo', lang), { name: s.alertName ?? '', phone: s.alertPhone ?? '' })}
        {done && <span role="status" className="success"> {done}</span>}</p>
      <button type="button" className="btn ghost" onClick={() => { setOpen(true); setDone(null); }}>{t('dxChangeAlert', lang)}</button>
    </div>
  );
  return (
    <form className="mini-form" noValidate aria-label={t('dxAlertForm', lang)} onSubmit={(e) => void submit(e)}>
      <p className="muted small">{t(s.configured ? 'dxAlertChangeNote' : 'dxAlertFirst', lang)}</p>
      <div className="field">
        <label htmlFor={`${id}-n`}>{t('dxAlertName', lang)}</label>
        <input id={`${id}-n`} value={name} onChange={(e) => setName(e.target.value)} maxLength={100} lang={lang} />
      </div>
      <div className="field">
        <label htmlFor={`${id}-p`}>{t('dxAlertPhone', lang)}</label>
        <input id={`${id}-p`} value={phone} onChange={(e) => setPhone(e.target.value)} inputMode="tel" maxLength={14} autoComplete="tel-national" />
      </div>
      <div className="field">
        <label htmlFor={`${id}-l`}>{t('dxAlertLang', lang)}</label>
        <select id={`${id}-l`} value={alertLang} onChange={(e) => setAlertLang(e.target.value as Lang)}>
          {LANGS.map((l) => <option key={l} value={l}>{LANG_NAMES[l]}</option>)}
        </select>
      </div>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions">
        <button type="submit" className="btn primary" disabled={busy}>{t('dxSaveAlert', lang)}</button>
        {s.configured && <button type="button" className="btn ghost" onClick={() => setOpen(false)}>{t('cancel', lang)}</button>}
      </div>
    </form>
  );
}

function NewExportForm({ lang, branches, onMade }: { lang: Lang; branches: readonly BranchRef[]; onMade: (e: Export) => void }) {
  const [branch, setBranch] = useState('');
  const [contact, setContact] = useState(false);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (reason.trim().length < 10) { setErr(t('dxErrReason', lang)); return; }
    setBusy(true); setErr(null);
    try {
      onMade((await createExport({ kind: 'PATIENTS', withContact: contact, reason: reason.trim(), ...(branch ? { branchId: branch } : {}) })).data as Export);
      setReason(''); setContact(false);
    } catch (ex) { setErr(problem(ex, lang)); }
    finally { setBusy(false); }
  };
  return (
    <form className="mini-form" noValidate aria-label={t('dxAsk', lang)} onSubmit={(e) => void submit(e)}>
      <div className="field">
        <label htmlFor={`${id}-b`}>{t('dxWhichPatients', lang)}</label>
        <select id={`${id}-b`} value={branch} onChange={(e) => setBranch(e.target.value)}>
          <option value="">{t('dxAllBranches', lang)}</option>
          {branches.map((b) => <option key={b.id} value={b.id}>{fill(t('dxRegisteredAt', lang), { branch: b.name })}</option>)}
        </select>
      </div>
      <label className="choice">
        <input type="checkbox" checked={contact} onChange={(e) => setContact(e.target.checked)} />
        <span>{t('dxIncludeMobiles', lang)}</span>
      </label>
      <div className="field">
        <label htmlFor={`${id}-r`}>{t('dxWhy', lang)}</label>
        <textarea id={`${id}-r`} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} rows={2} lang={lang} />
      </div>
      <p className="muted small">{t('dxWhatGoes', lang)}</p>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn primary" disabled={busy}>{t('dxAsk', lang)}</button></div>
    </form>
  );
}

function Ready({ lang, e, onDone }: { lang: Lang; e: Export; onDone: () => void }) {
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const hid = useId();
  return (
    <div className="panel new-link" role="region" aria-labelledby={hid}>
      <h3 id={hid} className="plain">{fill(t('dxReadyTitle', lang), { ref: e.ref })}</h3>
      <p className="notice">{fill(t('dxReadyNote', lang), { end: e.alertPhoneEnd, until: when(e.expiresAt, lang) })}</p>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions">
        <button type="button" className="btn primary" disabled={busy} onClick={() => {
          setBusy(true); setErr(null);
          downloadExport(e).then(onDone).catch((x) => { setErr(problem(x, lang)); setBusy(false); });
        }}>{t('dxDownload', lang)}</button>
      </div>
    </div>
  );
}
