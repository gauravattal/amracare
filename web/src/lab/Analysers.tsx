// DEV-096 (handbook 9bl): lab analysers. AnalysersPanel (LAB_MANAGE): add an analyser (name, model, HL7 or ASTM);
// its key for the lab bridge is shown once; switch one off or on; when it last sent. UnmatchedResults (lab desk):
// results whose sample id matched no open test, with "Attach to the test with sample id".
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  addAnalyser, attachSpecimen, listAnalysers, listUnmatchedSpecimens, switchAnalyserOff, switchAnalyserOn,
  type Analyser, type AnalyserKey, type UnmatchedSpecimen,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';

const when = (iso: string, lang: Lang) =>
  new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

export function AnalysersPanel({ lang }: { lang: Lang }) {
  const id = useId();
  const [list, setList] = useState<Analyser[]>([]);
  const [made, setMade] = useState<AnalyserKey | null>(null);
  const [name, setName] = useState(''); const [model, setModel] = useState(''); const [protocol, setProtocol] = useState<'HL7' | 'ASTM'>('HL7');
  const [error, setError] = useState<string | null>(null);
  const load = useCallback(() => { listAnalysers().then((r) => setList(r.data as Analyser[])).catch(() => setList([])); }, []);
  useEffect(() => { load(); }, [load]);
  const add = (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    addAnalyser({ name: name.trim(), model: model.trim(), protocol }).then((r) => { setMade(r.data as AnalyserKey); setName(''); setModel(''); load(); })
      .catch((x) => setError(x instanceof ApiProblem && x.status === 400 ? t('anErrForm', lang) : t('suFailed', lang)));
  };
  const toggle = (a: Analyser) => (a.active ? switchAnalyserOff(a.id) : switchAnalyserOn(a.id)).then(load).catch(() => setError(t('suFailed', lang)));
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('anTitle', lang)}</h2>
      <p className="muted">{t('anLead', lang)}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      {made && (
        <div role="status" className="success stack">
          <p>{fill(t('anKeyShown', lang), { name: made.analyser.name })}</p>
          <p><code className="mono">{made.key}</code></p>
        </div>
      )}
      <form onSubmit={add} className="stack" aria-label={t('anAdd', lang)}>
        <label htmlFor={`${id}-n`}>{t('anName', lang)}</label>
        <input id={`${id}-n`} value={name} onChange={(e) => setName(e.target.value)} minLength={2} maxLength={60} required />
        <label htmlFor={`${id}-m`}>{t('anModel', lang)}</label>
        <input id={`${id}-m`} value={model} onChange={(e) => setModel(e.target.value)} minLength={2} maxLength={60} required placeholder="Mindray BC-5150" />
        <label htmlFor={`${id}-p`}>{t('anProtocol', lang)}</label>
        <select id={`${id}-p`} value={protocol} onChange={(e) => setProtocol(e.target.value as 'HL7' | 'ASTM')}>
          <option value="HL7">HL7 v2 (MLLP)</option><option value="ASTM">ASTM E1381/E1394</option>
        </select>
        <p><button type="submit" className="btn primary">{t('anAdd', lang)}</button></p>
      </form>
      {list.length === 0 && <p className="muted">{t('anNone', lang)}</p>}
      <ul className="results" aria-label={t('anTitle', lang)}>
        {list.map((a) => (
          <li key={a.id} className="row-between">
            <span><strong>{a.name}</strong> · {a.model} · {a.protocol}{!a.active && <> · <strong>{t('anOff', lang)}</strong></>}
              <span className="muted small"> · {a.lastMessageAt ? fill(t('anLast', lang), { when: when(a.lastMessageAt, lang) }) : t('anNever', lang)}</span></span>
            <button type="button" className="btn" onClick={() => void toggle(a)}>{t(a.active ? 'anSwitchOff' : 'anSwitchOn', lang)}<span className="sr-only"> {a.name}</span></button>
          </li>
        ))}
      </ul>
    </section>
  );
}

export function UnmatchedResults({ lang }: { lang: Lang }) {
  const id = useId();
  const [list, setList] = useState<UnmatchedSpecimen[]>([]);
  const [open, setOpen] = useState<string | null>(null);
  const [sample, setSample] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const load = useCallback(() => { listUnmatchedSpecimens().then((r) => setList(r.data as UnmatchedSpecimen[])).catch(() => setList([])); }, []);
  useEffect(() => { load(); const h = setInterval(load, 60_000); return () => clearInterval(h); }, [load]);
  if (list.length === 0 && !done) return null;
  const attach = (u: UnmatchedSpecimen) => (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    attachSpecimen(u.id, { sampleId: sample.trim() }).then(() => { setOpen(null); setSample(''); setDone(fill(t('anAttached', lang), { sample: sample.trim().toUpperCase() })); load(); })
      .catch((x) => setError(x instanceof ApiProblem && x.code === 'sample-not-found' ? t('anErrSample', lang) : x instanceof ApiProblem && x.status === 400 ? t('anErrSample', lang) : t('suFailed', lang)));
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{fill(t('anUnmatched', lang), { n: String(list.length) })}</h2>
      <p className="muted">{t('anUnmatchedLead', lang)}</p>
      {done && <p role="status" className="success">{done}</p>}
      <ul className="results" aria-labelledby={`${id}-h`}>
        {list.map((u) => (
          <li key={u.id} className="stack">
            <span><strong>{fill(t('anSent', lang), { sample: u.sampleId })}</strong> · {u.analyser} · {when(u.receivedAt, lang)}</span>
            <span className="small">{u.values.map((v) => `${v.name} ${v.value}${v.units ? ` ${v.units}` : ''}${v.flag ? ` (${v.flag})` : ''}`).join('; ')}</span>
            {open === u.id ? (
              <form onSubmit={attach(u)} className="row-gap" aria-label={fill(t('anAttachFor', lang), { sample: u.sampleId })}>
                {error && <p role="alert" className="notice">{error}</p>}
                <label htmlFor={`${id}-${u.id}`}>{t('anRightSample', lang)}</label>
                <input id={`${id}-${u.id}`} value={sample} onChange={(e) => setSample(e.target.value)} maxLength={10} pattern="[0-9A-Fa-f]{10}" required className="mono" />
                <button type="submit" className="btn primary">{t('anAttach', lang)}</button>
              </form>
            ) : <span><button type="button" className="btn" onClick={() => { setOpen(u.id); setSample(''); setError(null); }}>{t('anAttach', lang)}<span className="sr-only"> {u.sampleId}</span></button></span>}
          </li>
        ))}
      </ul>
    </section>
  );
}
