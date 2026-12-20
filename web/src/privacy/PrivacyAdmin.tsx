// DEV-045 (handbook 9ac): the Privacy screen (PRIVACY_MANAGE). Data-rights requests, soonest due first, answered
// only with an identity check; the access summary to print; the hospital's privacy contact and retention; the notice
// in English, Marathi and Hindi, published as a new version.
import { useCallback, useEffect, useId, useState } from 'react';
import { apiBlob } from '../api/client';
import {
  decideDataRequest, getPrivacyNotice, getPrivacySettings, listDataRequests, publishPrivacyNotice, savePrivacySettings,
  type DataRequest, type PrivacyNotice, type PrivacySettings,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { privacyProblem } from './PrivacyPanel';
import { due, KIND_KEY, mobile, placeholders, type Kind } from './privacy';

async function openSummary(id: string) {
  const blob = await apiBlob(`/api/privacy/requests/${id}/summary`);
  const href = URL.createObjectURL(new Blob([blob], { type: 'text/html' }));
  window.open(href, '_blank');
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
}

export function PrivacyAdmin({ lang }: { lang: Lang }) {
  const [stamp, setStamp] = useState(0);
  return (
    <div className="stack dash">
      <Requests lang={lang} stamp={stamp} />
      <SettingsForm lang={lang} onSaved={() => setStamp((s) => s + 1)} />
      <NoticeEditor lang={lang} stamp={stamp} />
    </div>
  );
}

function Requests({ lang, stamp }: { lang: Lang; stamp: number }) {
  const id = useId();
  const [openOnly, setOpenOnly] = useState(true);
  const [list, setList] = useState<DataRequest[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const load = useCallback(async () => {
    try { setList((await listDataRequests({ openOnly })).data as DataRequest[]); setError(null); }
    catch (e) { setError(privacyProblem(e, lang)); }
  }, [openOnly, lang]);
  useEffect(() => { void load(); }, [load, stamp]);
  const overdue = list?.filter((r) => r.status === 'OPEN' && r.daysLeft < 0).length ?? 0;
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pvRequestsTitle', lang)}</h2>
      <p className="muted">{t('pvRequestsLead', lang)}</p>
      <label className="check"><input type="checkbox" checked={openOnly} onChange={(e) => setOpenOnly(e.target.checked)} /> {t('pvOpenOnly', lang)}</label>
      {overdue > 0 && <p role="alert" className="notice">{fill(t('pvOverdueCount', lang), { n: overdue })}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {list && list.length === 0 && <p>{t(openOnly ? 'pvNoOpen' : 'pvNoRequests', lang)}</p>}
      {list?.map((r) => <RequestCard key={r.id} lang={lang} r={r} onDone={load} />)}
    </section>
  );
}

function RequestCard({ lang, r, onDone }: { lang: Lang; r: DataRequest; onDone: () => void }) {
  const id = useId();
  const [identity, setIdentity] = useState(r.identityCheck ?? '');
  const [response, setResponse] = useState('');
  const [error, setError] = useState<string | null>(null);
  const d = due(r.daysLeft, r.status);
  const decide = async (outcome: 'DONE' | 'REFUSED') => {
    if (identity.trim().length < 3) { setError(t('pvErrIdentity', lang)); return; }
    if (response.trim().length < 10) { setError(t('pvErrResponse', lang)); return; }
    try { await decideDataRequest(r.id, { outcome, response: response.trim(), identityCheck: identity.trim() }); onDone(); }
    catch (e) { setError(privacyProblem(e, lang)); }
  };
  const title = `${t(KIND_KEY[r.kind as Kind], lang)}: ${r.patientName} (${r.patientNumber})`;
  return (
    <article className="card" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`}>{title}</h3>
      <p>{r.details}</p>
      <p className="muted">{fill(t('pvReceived', lang), {
        date: new Date(r.receivedAt).toLocaleDateString('en-IN'), by: r.madeBy === 'SELF' ? t('pvBySelf', lang) : `${r.madeByName ?? ''}`,
        channel: t(r.channel === 'APP' ? 'pvChannelApp' : 'pvChannelDesk', lang), name: r.receivedName,
      })} · <strong className={d.urgent ? 'warn-text' : undefined}>{fill(t(d.key, lang), { n: d.n })}</strong></p>
      {r.status !== 'OPEN' ? <p>{t(r.status === 'DONE' ? 'pvDone' : 'pvRefused', lang)}: {r.response}{r.retainUntil ? ` · ${fill(t('pvRetainUntil', lang), { date: r.retainUntil })}` : ''}</p> : <>
        {r.kind === 'ACCESS' && <p><button type="button" className="btn ghost" onClick={() => void openSummary(r.id).catch((e) => setError(privacyProblem(e, lang)))}>{t('pvOpenSummary', lang)}</button></p>}
        {r.kind === 'CORRECTION' && <p className="muted">{t('pvCorrectionHint', lang)}</p>}
        {r.kind === 'ERASURE' && <p className="notice">{t('pvErasureHint', lang)}</p>}
        <label htmlFor={`${id}-i`}>{t('pvIdentity', lang)}</label>
        <input id={`${id}-i`} value={identity} onChange={(e) => setIdentity(e.target.value)} />
        <label htmlFor={`${id}-r`}>{t('pvResponse', lang)}</label>
        <textarea id={`${id}-r`} rows={3} value={response} onChange={(e) => setResponse(e.target.value)} />
        {error && <p role="alert" className="notice">{error}</p>}
        <div className="actions">
          <button type="button" className="btn primary" onClick={() => void decide('DONE')}>{t('pvMarkDone', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => void decide('REFUSED')}>{t('pvRefuse', lang)}</button>
        </div>
      </>}
    </article>
  );
}

const EMPTY: PrivacySettings = { officerName: '', officerPhone: '', officerEmail: '', website: '', recordYears: 3, billYears: 8, processors: '' };

function SettingsForm({ lang, onSaved }: { lang: Lang; onSaved: () => void }) {
  const id = useId();
  const [f, setF] = useState<PrivacySettings>(EMPTY);
  const [phone, setPhone] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  useEffect(() => {
    getPrivacySettings().then((r) => { if (r.data) { const s = r.data as PrivacySettings; setF(s); setPhone(s.officerPhone); } }).catch(() => undefined);
  }, []);
  const set = (p: Partial<PrivacySettings>) => setF({ ...f, ...p });
  const save = async () => {
    setError(null); setNote(null);
    const ph = mobile(phone);
    if (!f.officerName.trim() || !ph || !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(f.officerEmail) || !f.processors.trim()) { setError(t('pvErrSettingsForm', lang)); return; }
    try {
      await savePrivacySettings({ ...f, officerPhone: ph, website: f.website?.trim() ? f.website.trim() : undefined });
      setNote(t('pvSettingsSaved', lang)); onSaved();
    } catch (e) { setError(privacyProblem(e, lang)); }
  };
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pvSettingsTitle', lang)}</h2>
      <div className="stack-gap">
        <label htmlFor={`${id}-n`}>{t('pvOfficerName', lang)}</label><input id={`${id}-n`} value={f.officerName} onChange={(e) => set({ officerName: e.target.value })} />
        <label htmlFor={`${id}-p`}>{t('pvOfficerPhone', lang)}</label><input id={`${id}-p`} inputMode="tel" value={phone} onChange={(e) => setPhone(e.target.value)} />
        <label htmlFor={`${id}-e`}>{t('pvOfficerEmail', lang)}</label><input id={`${id}-e`} type="email" value={f.officerEmail} onChange={(e) => set({ officerEmail: e.target.value })} />
        <label htmlFor={`${id}-w`}>{t('pvWebsite', lang)}</label><input id={`${id}-w`} type="url" value={f.website ?? ''} onChange={(e) => set({ website: e.target.value })} />
        <label htmlFor={`${id}-r`}>{t('pvRecordYears', lang)}</label>
        <input id={`${id}-r`} type="number" min={3} max={30} value={f.recordYears} onChange={(e) => set({ recordYears: Number(e.target.value) })} aria-describedby={`${id}-rh`} />
        <p id={`${id}-rh`} className="muted">{t('pvRecordYearsHint', lang)}</p>
        <label htmlFor={`${id}-b`}>{t('pvBillYears', lang)}</label>
        <input id={`${id}-b`} type="number" min={6} max={30} value={f.billYears} onChange={(e) => set({ billYears: Number(e.target.value) })} />
        <label htmlFor={`${id}-s`}>{t('pvProcessors', lang)}</label>
        <textarea id={`${id}-s`} rows={2} value={f.processors} onChange={(e) => set({ processors: e.target.value })} aria-describedby={`${id}-sh`} />
        <p id={`${id}-sh`} className="muted">{t('pvProcessorsHint', lang)}</p>
      </div>
      {error && <p role="alert" className="notice">{error}</p>}
      {note && <p role="status" className="notice ok">{note}</p>}
      <p><button type="button" className="btn primary" onClick={() => void save()}>{t('save', lang)}</button></p>
    </section>
  );
}

function NoticeEditor({ lang, stamp }: { lang: Lang; stamp: number }) {
  const id = useId();
  const [n, setN] = useState<PrivacyNotice | null>(null);
  const [texts, setTexts] = useState({ en: '', mr: '', hi: '' });
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  useEffect(() => {
    getPrivacyNotice().then((r) => { const x = r.data as PrivacyNotice; setN(x); setTexts({ en: x.en, mr: x.mr, hi: x.hi }); })
      .catch((e) => setError(privacyProblem(e, lang)));
  }, [stamp, lang]);
  if (!n) return null;
  const left = [...new Set([...placeholders(texts.en), ...placeholders(texts.mr), ...placeholders(texts.hi)])];
  const publish = async () => {
    setError(null); setNote(null);
    try { const r = (await publishPrivacyNotice(texts)).data as PrivacyNotice; setN(r); setNote(fill(t('pvPublished', lang), { version: r.version ?? '' })); }
    catch (e) { setError(privacyProblem(e, lang)); }
  };
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pvNoticeTitle', lang)}</h2>
      <p role="status">{n.version == null ? t('pvNoticeDraft', lang)
        : fill(t('pvNoticeVersion', lang), { version: n.version, date: n.publishedAt ? new Date(n.publishedAt).toLocaleDateString('en-IN') : '', name: n.publishedName ?? '' })}</p>
      <p className="muted">{t('pvNoticeReview', lang)}</p>
      {(['en', 'mr', 'hi'] as const).map((l) => (
        <div key={l} className="stack-gap">
          <label htmlFor={`${id}-${l}`}>{t(l === 'en' ? 'langEn' : l === 'mr' ? 'langMr' : 'langHi', lang)}</label>
          <textarea id={`${id}-${l}`} lang={l} rows={10} value={texts[l]} onChange={(e) => setTexts({ ...texts, [l]: e.target.value })} />
        </div>))}
      {!n.settingsReady && <p className="notice">{t('pvErrSettings', lang)}</p>}
      {left.length > 0 && <p className="notice">{fill(t('pvPlaceholdersLeft', lang), { list: left.join(', ') })}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {note && <p role="status" className="notice ok">{note}</p>}
      <p><button type="button" className="btn primary" disabled={!n.settingsReady || left.length > 0} onClick={() => void publish()}>{t('pvPublish', lang)}</button></p>
    </section>
  );
}
