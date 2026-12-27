// DEV-033 Lab & investigations (LAB_RESULT_UPLOAD: reception, nurses; LAB_MANAGE: admin, owner), handbook 9p.
// Tests waiting for results at the branch (urgent first) with an upload form each (report file, PDF or photo, up to
// 10 MB; summary; abnormal; the report's date; for a resulted test a correction reason). Admins also keep the test list.
import { AnalysersPanel, UnmatchedResults } from './Analysers';
import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import {
  addLabTest, addStarterLabTests, listPendingLabWork, searchLabTests, updateLabTest, uploadLabResult,
  type LabStarterResult, type LabTest, type LabWork,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { categoryText, fileProblem, LAB_CATEGORIES, labProblem, newUploadId, type LabCategory } from '../clinical/lab';
import { whenText } from '../clinical/notes';
import { todayIst } from '../schedules/schedules';
import { t, type Lang } from '../i18n';

export function LabDesk({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canUpload = permissions.includes('LAB_RESULT_UPLOAD') || permissions.includes('LAB_ORDER');
  return (
    <>
      {canUpload && <UnmatchedResults lang={lang} />}
      {canUpload && <Pending lang={lang} />}
      {permissions.includes('LAB_MANAGE') && <TestList lang={lang} />}
      {permissions.includes('LAB_MANAGE') && <AnalysersPanel lang={lang} />}
    </>
  );
}

function Pending({ lang }: { lang: Lang }) {
  const [rows, setRows] = useState<LabWork[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => { listPendingLabWork().then((r) => setRows(r.data as LabWork[])).catch(() => setRows([])); }, []);
  useEffect(() => { load(); const h = setInterval(load, 30_000); return () => clearInterval(h); }, [load]);
  if (rows === null) return <p role="status" className="muted">{t('loading', lang)}</p>;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('labPending', lang)} ({rows.length})</h2>
      {done && <p role="status" className="success">{done}</p>}
      {rows.length === 0 ? <p className="muted">{t('labPendingNone', lang)}</p> : (
        <ul className="results" aria-labelledby={`${id}-h`}>
          {rows.map((w) => (
            <li key={w.itemId} className="stack">
              <div className="row-between">
                <span><strong>{w.patientName}</strong> · {w.patientNumber} · <strong>{w.testName}</strong> · {t('anSampleId', lang)} <strong className="mono">{w.sampleId}</strong>
                  {w.urgency === 'URGENT' && <span className="pill warn">{t('labUrgent', lang)}</span>}
                  <span className="muted small"> · {fill(t('labOrdered', lang), { when: whenText(w.orderedAt, lang), name: w.orderedByName })}{w.note ? ` · ${w.note}` : ''}</span></span>
                <button type="button" className="btn" aria-expanded={open === w.itemId} onClick={() => { setOpen(open === w.itemId ? null : w.itemId); setDone(null); }}>
                  {t('labUpload', lang)}</button>
              </div>
              {open === w.itemId && <UploadForm lang={lang} work={w} onDone={() => {
                setOpen(null); setDone(fill(t('labUploaded', lang), { test: w.testName, name: w.patientName })); load();
              }} />}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function UploadForm({ lang, work, onDone }: { lang: Lang; work: LabWork; onDone: () => void }) {
  const [file, setFile] = useState<File | null>(null);
  const [summary, setSummary] = useState('');
  const [abnormal, setAbnormal] = useState(false);
  const [reportedOn, setReportedOn] = useState(todayIst());
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const uploadId = useRef(newUploadId());   // kept across retries of this form, so a repeated upload is saved once
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const bad = fileProblem(file);
    if (bad) { setError(t(bad, lang)); return; }
    setBusy(true); setError(null);
    try {
      await uploadLabResult(work.itemId, { uploadId: uploadId.current, summary: summary.trim() || undefined, abnormal,
        reportedOn: reportedOn || undefined }, { file: file! });
      onDone();
    } catch (x) { setError(labProblem(x, lang)); } finally { setBusy(false); }
  };
  return (
    <form className="lab-upload stack" noValidate onSubmit={(e) => void submit(e)} aria-label={`${t('labUpload', lang)}: ${work.patientName}, ${work.testName}`}>
      <div className="field"><label htmlFor={`${id}-f`}>{t('labFile', lang)}</label>
        <input id={`${id}-f`} type="file" accept="application/pdf,image/jpeg,image/png" capture="environment"
          onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></div>
      <div className="field"><label htmlFor={`${id}-s`}>{t('labSummary', lang)}</label>
        <input id={`${id}-s`} value={summary} maxLength={500} lang={lang} onChange={(e) => setSummary(e.target.value)} /></div>
      <div className="field"><label htmlFor={`${id}-d`}>{t('labReportedOn', lang)}</label>
        <input id={`${id}-d`} type="date" value={reportedOn} max={todayIst()} onChange={(e) => setReportedOn(e.target.value)} /></div>
      <label className="choice"><input type="checkbox" checked={abnormal} onChange={(e) => setAbnormal(e.target.checked)} /> {t('labMarkAbnormal', lang)}</label>
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions"><button type="submit" className="btn primary" disabled={busy}>{t('labUpload', lang)}</button></div>
    </form>
  );
}

function TestList({ lang }: { lang: Lang }) {
  const [q, setQ] = useState('');
  const [list, setList] = useState<LabTest[] | null>(null);
  const [adding, setAdding] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [f, setF] = useState({ code: '', name: '', category: 'BLOOD' as LabCategory, sample: '' });
  const id = useId();
  const load = useCallback(() => {
    searchLabTests({ q: q.trim(), includeInactive: true, limit: 200 }).then((r) => setList(r.data as LabTest[])).catch(() => setList([]));
  }, [q]);
  useEffect(() => { const h = setTimeout(load, 250); return () => clearTimeout(h); }, [load]);
  const run = async (fn: () => Promise<unknown>, ok?: string) => {
    setError(null); setNote(null);
    try { await fn(); if (ok) setNote(ok); load(); return true; } catch (e) { setError(labProblem(e, lang)); return false; }
  };
  const add = async (e: FormEvent) => {
    e.preventDefault();
    if (!f.code.trim() || !f.name.trim()) { setError(t('errRxInput', lang)); return; }
    if (await run(() => addLabTest({ code: f.code.trim(), name: f.name.trim(), category: f.category, sample: f.sample.trim() || undefined }))) {
      setAdding(false); setF({ code: '', name: '', category: 'BLOOD', sample: '' });
    }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('labTests', lang)}</h2>
      {note && <p role="status" className="success">{note}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button type="button" className="btn" onClick={() => setAdding(!adding)}>{t('labTestAdd', lang)}</button>
        <button type="button" className="btn" onClick={() => void run(async () => {
          const r = (await addStarterLabTests()).data as LabStarterResult;
          setNote(fill(t('drugStarterDone', lang), { added: r.added, there: r.alreadyThere }));
        })}>{t('labTestStarter', lang)}</button>
      </div>
      {adding && (
        <form className="stack" noValidate onSubmit={(e) => void add(e)} aria-label={t('labTestAdd', lang)}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-c`}>{t('labTestCode', lang)}</label><input id={`${id}-c`} value={f.code} maxLength={20} onChange={(e) => setF({ ...f, code: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-n`}>{t('labTestName', lang)}</label><input id={`${id}-n`} value={f.name} maxLength={120} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-k`}>{t('labTestCategory', lang)}</label>
              <select id={`${id}-k`} value={f.category} onChange={(e) => setF({ ...f, category: e.target.value as LabCategory })}>
                {LAB_CATEGORIES.map((c) => <option key={c} value={c}>{categoryText(c, lang)}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-s`}>{t('labTestSample', lang)}</label><input id={`${id}-s`} value={f.sample} maxLength={60} onChange={(e) => setF({ ...f, sample: e.target.value })} /></div>
          </div>
          <div className="actions"><button type="submit" className="btn primary">{t('save', lang)}</button></div>
        </form>
      )}
      <div className="field"><label htmlFor={`${id}-q`}>{t('drugSearch', lang)}</label>
        <input id={`${id}-q`} type="search" value={q} autoComplete="off" onChange={(e) => setQ(e.target.value)} /></div>
      {list && (list.length === 0 ? <p className="muted">{t('drugNone', lang)}</p> : (
        <ul className="results" aria-label={t('labTests', lang)}>
          {list.map((x) => (
            <li key={x.id}>
              <span><strong>{x.name}</strong> <span className="mono small">{x.code}</span> <span className="muted small">· {categoryText(x.category, lang)}{x.sample ? ` · ${x.sample}` : ''}</span>
                {!x.active && <span className="pill warn">{t('drugOff', lang)}</span>}</span>
              <button type="button" className="btn ghost" aria-label={`${t(x.active ? 'labTestOff' : 'labTestOn', lang)}: ${x.name}`}
                onClick={() => void run(() => updateLabTest(x.id, { code: x.code, name: x.name, category: x.category, sample: x.sample, active: !x.active, version: x.version }))}>
                {t(x.active ? 'labTestOff' : 'labTestOn', lang)}</button>
            </li>
          ))}
        </ul>
      ))}
    </section>
  );
}
