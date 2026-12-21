// DEV-020 /setup "Set up your hospital" (SETTINGS_MANAGE; handbook 9ag, 10.1 point 33). The checklist from the server
// with what is done; hospital details and branches; departments; and the steps that have screens of their own, with
// the starter lists one click away. Everything here can be changed later.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  addBranch, addDepartment, addStarterCharges, addStarterDrugs, addStarterLabTests, getHospitalDetails, getSetupChecklist,
  listBranchDetails, listDepartments, saveHospitalDetails, updateBranch, updateDepartment,
  type BranchDetails, type Checklist, type Department, type HospitalDetails,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

type Kind = 'CLINIC' | 'HOSPITAL' | 'NURSING_HOME' | 'DIAGNOSTIC_CENTRE';
const KINDS: readonly { value: Kind; label: Key }[] = [
  { value: 'CLINIC', label: 'suKindClinic' }, { value: 'HOSPITAL', label: 'suKindHospital' },
  { value: 'NURSING_HOME', label: 'suKindNursing' }, { value: 'DIAGNOSTIC_CENTRE', label: 'suKindDiagnostic' },
];
/** The steps with a screen of their own: where to go, and a starter list to add in one click. */
const ELSEWHERE: Record<string, { label: Key; hint: Key; path: string; starter?: () => Promise<unknown> }> = {
  doctors: { label: 'stDoctors', hint: 'stDoctorsHint', path: '/schedules' },
  schedules: { label: 'stSchedules', hint: 'stSchedulesHint', path: '/schedules' },
  prices: { label: 'stPrices', hint: 'stPricesHint', path: '/billing', starter: addStarterCharges },
  messages: { label: 'stMessages', hint: 'stMessagesHint', path: '/settings' },
  staff: { label: 'stStaff', hint: 'stStaffHint', path: '/staff' },
  medicines: { label: 'stMedicines', hint: 'stMedicinesHint', path: '/medicines', starter: addStarterDrugs },
  lab: { label: 'stLab', hint: 'stLabHint', path: '/lab', starter: addStarterLabTests },
  privacy: { label: 'stPrivacy', hint: 'stPrivacyHint', path: '/privacy' },
};

function problem(x: unknown, lang: Lang): string {
  const byCode: Record<string, Key> = {
    'bad-phone': 'stErrPhone', 'bad-gstin': 'stErrGstin', 'bad-prefix': 'stErrPrefix', 'prefix-in-use': 'stErrPrefixUsed',
    'branch-exists': 'stErrBranchExists', 'last-branch': 'stErrLastBranch', 'department-exists': 'stErrDeptExists',
  };
  if (x instanceof ApiProblem && byCode[x.code]) return t(byCode[x.code], lang);
  if (x instanceof ApiProblem && x.status === 403) return t('errForbidden', lang);
  if (x instanceof ApiProblem && x.status === 400) return t('suErrForm', lang);
  return t('suFailed', lang);
}
const local = (p?: string | null) => (p ? p.replace(/^\+91/, '') : '');

export function SetupScreen({ lang, go }: { lang: Lang; go: (path: string) => void }) {
  const [list, setList] = useState<Checklist | null>(null);
  const [error, setError] = useState<string | null>(null);
  const reload = useCallback(() => getSetupChecklist().then((r) => setList(r.data as Checklist)).catch((e) => setError(problem(e, lang))), [lang]);
  useEffect(() => { void reload(); }, [reload]);
  const step = (k: string) => list?.steps.find((s) => s.key === k);
  return (
    <section aria-labelledby="setup-h" className="stack-gap">
      <h2 id="setup-h">{t('stTitle', lang)}</h2>
      {error && <p role="alert" className="notice">{error}</p>}
      {list && <>
        <p className="muted">{t('stLead', lang)}</p>
        <p role="status"><strong>{fill(t('stProgress', lang), { done: String(list.done), all: String(list.required) })}</strong>
          {list.done === list.required && <span className="success"> {t('stAllDone', lang)}</span>}</p>
        <progress max={list.required} value={list.done} aria-label={t('stTitle', lang)} />
        <Hospital lang={lang} done={!!step('hospital')?.done} onChange={() => void reload()} />
        <Departments lang={lang} done={!!step('departments')?.done} onChange={() => void reload()} />
        <section aria-labelledby="setup-next-h">
          <h3 id="setup-next-h">{t('stNext', lang)}</h3>
          <ul className="results">
            {list.steps.filter((s) => ELSEWHERE[s.key]).map((s) => {
              const e = ELSEWHERE[s.key];
              return (
                <li key={s.key} className="row-between">
                  <span>
                    <span aria-hidden="true">{s.done ? '✓ ' : '○ '}</span>
                    <strong>{t(e.label, lang)}</strong>{s.optional && <span className="muted small"> ({t('stOptional', lang)})</span>}
                    <span className="sr-only">: {t(s.done ? 'stDone' : 'stNotDone', lang)}</span>
                    <br /><span className="muted small">{t(e.hint, lang)}{s.count > 0 ? ` · ${fill(t('stCount', lang), { n: String(s.count) })}` : ''}</span>
                  </span>
                  <span className="actions">
                    {e.starter && !s.done && <Starter lang={lang} name={t(e.label, lang)} run={e.starter} onDone={() => void reload()} />}
                    <button type="button" className="btn ghost" onClick={() => go(e.path)}>{t('stOpen', lang)}<span className="sr-only"> {t(e.label, lang)}</span></button>
                  </span>
                </li>
              );
            })}
          </ul>
        </section>
      </>}
    </section>
  );
}

function Starter({ lang, name, run, onDone }: { lang: Lang; name: string; run: () => Promise<unknown>; onDone: () => void }) {
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  return <>
    <button type="button" className="btn" disabled={busy} onClick={() => { setBusy(true); setErr(null); run().then(onDone).catch((x) => setErr(problem(x, lang))).finally(() => setBusy(false)); }}>
      {t('stAddStarter', lang)}<span className="sr-only"> {name}</span></button>
    {err && <span role="alert" className="notice">{err}</span>}
  </>;
}

function Hospital({ lang, done, onChange }: { lang: Lang; done: boolean; onChange: () => void }) {
  const [h, setH] = useState<HospitalDetails | null>(null);
  const [branches, setBranches] = useState<BranchDetails[] | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [saved, setSaved] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => {
    getHospitalDetails().then((r) => setH(r.data as HospitalDetails)).catch((e) => setErr(problem(e, lang)));
    listBranchDetails().then((r) => setBranches(r.data as BranchDetails[])).catch((e) => setErr(problem(e, lang)));
  }, [lang]);
  useEffect(() => { load(); }, [load]);
  const [form, setForm] = useState<{ name: string; city: string; kind: Kind; phone: string } | null>(null);
  useEffect(() => { if (h) setForm({ name: h.name, city: h.city, kind: (h.kind as Kind | undefined) ?? 'CLINIC', phone: local(h.phone) }); }, [h]);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (!form) return;
    setErr(null); setSaved(null);
    try { setH((await saveHospitalDetails({ name: form.name.trim(), city: form.city.trim(), kind: form.kind, phone: form.phone })).data as HospitalDetails); setSaved(t('saved', lang)); onChange(); }
    catch (x) { setErr(problem(x, lang)); }
  };
  return (
    <section aria-labelledby={`${id}-h`} className="panel">
      <h3 id={`${id}-h`}>{done ? '✓ ' : ''}{t('stHospital', lang)}</h3>
      <p className="muted small">{t('stHospitalHint', lang)}</p>
      {h && form && (
        <form noValidate aria-label={t('stHospital', lang)} onSubmit={(e) => void save(e)} className="mini-form">
          <p className="muted small">{fill(t('stShortName', lang), { code: h.code })}</p>
          <div className="field"><label htmlFor={`${id}-n`}>{t('suHospitalName', lang)}</label>
            <input id={`${id}-n`} value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} maxLength={120} /></div>
          <div className="field"><label htmlFor={`${id}-k`}>{t('suKind', lang)}</label>
            <select id={`${id}-k`} value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value as Kind })}>
              {KINDS.map((k) => <option key={k.value} value={k.value}>{t(k.label, lang)}</option>)}</select></div>
          <div className="field"><label htmlFor={`${id}-c`}>{t('suCity', lang)}</label>
            <input id={`${id}-c`} value={form.city} onChange={(e) => setForm({ ...form, city: e.target.value })} maxLength={60} /></div>
          <div className="field"><label htmlFor={`${id}-p`}>{t('stHospitalPhone', lang)}</label>
            <input id={`${id}-p`} value={form.phone} onChange={(e) => setForm({ ...form, phone: e.target.value })} inputMode="tel" maxLength={14} /></div>
          {saved && <p role="status" className="success">{saved}</p>}
          <div className="actions"><button type="submit" className="btn">{t('stSaveHospital', lang)}</button></div>
        </form>
      )}
      {err && <p role="alert" className="notice">{err}</p>}
      <h4>{t('stBranches', lang)}</h4>
      <ul className="results" aria-label={t('stBranches', lang)}>
        {branches?.map((b) => <BranchRow key={b.id} lang={lang} b={b} onSaved={() => { load(); onChange(); }} />)}
      </ul>
      <NewBranchForm lang={lang} onMade={() => { load(); onChange(); }} />
    </section>
  );
}

function BranchRow({ lang, b, onSaved }: { lang: Lang; b: BranchDetails; onSaved: () => void }) {
  const [open, setOpen] = useState(!b.address || !b.phone);
  const [f, setF] = useState({ name: b.name, address: b.address ?? '', phone: local(b.phone), gstin: b.gstin ?? '', registrationNumber: b.registrationNumber ?? '', beds: String(b.beds) });
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const save = async (e: FormEvent, active = b.active) => {
    e.preventDefault();
    setErr(null);
    try {
      await updateBranch(b.id, { name: f.name.trim(), address: f.address, phone: f.phone, gstin: f.gstin, registrationNumber: f.registrationNumber, beds: Number(f.beds) || 0, active });
      setOpen(false); onSaved();
    } catch (x) { setErr(problem(x, lang)); }
  };
  return (
    <li className="stack">
      <div className="row-between">
        <span><strong>{b.name}</strong>{!b.active && <span className="muted"> ({t('stClosed', lang)})</span>}
          <span className="muted small"> · {b.mrnPrefix ? fill(t('stPrefixShown', lang), { prefix: b.mrnPrefix }) : ''}{b.address ? ` · ${b.address}` : ` · ${t('stNoAddress', lang)}`}</span></span>
        {!open && <button type="button" className="btn ghost" onClick={() => setOpen(true)}>{t('stEdit', lang)}<span className="sr-only"> {b.name}</span></button>}
      </div>
      {open && (
        <form noValidate aria-label={fill(t('stBranchForm', lang), { name: b.name })} onSubmit={(e) => void save(e)} className="mini-form">
          <div className="field"><label htmlFor={`${id}-n`}>{t('stBranchName', lang)}</label><input id={`${id}-n`} value={f.name} onChange={set('name')} maxLength={120} /></div>
          <div className="field"><label htmlFor={`${id}-a`}>{t('stAddress', lang)}</label><textarea id={`${id}-a`} value={f.address} onChange={set('address')} maxLength={300} rows={2} /></div>
          <div className="field"><label htmlFor={`${id}-p`}>{t('stBranchPhone', lang)}</label><input id={`${id}-p`} value={f.phone} onChange={set('phone')} inputMode="tel" maxLength={14} /></div>
          <div className="field"><label htmlFor={`${id}-g`}>{t('stGstin', lang)}</label><input id={`${id}-g`} value={f.gstin} onChange={set('gstin')} maxLength={15} className="mono" /></div>
          <div className="field"><label htmlFor={`${id}-r`}>{t('stRegistration', lang)}</label><input id={`${id}-r`} value={f.registrationNumber} onChange={set('registrationNumber')} maxLength={60} /></div>
          <div className="field"><label htmlFor={`${id}-b`}>{t('stBeds', lang)}</label><input id={`${id}-b`} value={f.beds} onChange={set('beds')} inputMode="numeric" maxLength={3} /></div>
          {err && <p role="alert" className="notice">{err}</p>}
          <div className="actions">
            <button type="submit" className="btn primary">{t('stSaveBranch', lang)}</button>
            {b.active
              ? <button type="button" className="btn ghost" onClick={(e) => void save(e as unknown as FormEvent, false)}>{t('stCloseBranch', lang)}</button>
              : <button type="button" className="btn ghost" onClick={(e) => void save(e as unknown as FormEvent, true)}>{t('stReopenBranch', lang)}</button>}
          </div>
        </form>
      )}
    </li>
  );
}

function NewBranchForm({ lang, onMade }: { lang: Lang; onMade: () => void }) {
  const [open, setOpen] = useState(false);
  const [f, setF] = useState({ name: '', address: '', phone: '', mrnPrefix: '', beds: '0' });
  const [err, setErr] = useState<string | null>(null);
  const [made, setMade] = useState<string | null>(null);
  const id = useId();
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  if (!open) return <p>{made && <span role="status" className="success">{made} </span>}<button type="button" className="btn" onClick={() => { setOpen(true); setMade(null); }}>{t('stAddBranch', lang)}</button></p>;
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!f.name.trim() || !f.mrnPrefix.trim()) { setErr(t('stErrBranchNeeds', lang)); return; }
    setErr(null);
    try {
      await addBranch({ name: f.name.trim(), address: f.address, phone: f.phone, mrnPrefix: f.mrnPrefix.trim().toUpperCase(), beds: Number(f.beds) || 0 });
      setOpen(false); setF({ name: '', address: '', phone: '', mrnPrefix: '', beds: '0' }); setMade(t('stBranchMade', lang)); onMade();
    } catch (x) { setErr(problem(x, lang)); }
  };
  return (
    <form noValidate aria-label={t('stAddBranch', lang)} onSubmit={(e) => void submit(e)} className="mini-form">
      <div className="field"><label htmlFor={`${id}-n`}>{t('stBranchName', lang)}</label><input id={`${id}-n`} value={f.name} onChange={set('name')} maxLength={120} /></div>
      <div className="field"><label htmlFor={`${id}-a`}>{t('stAddress', lang)}</label><textarea id={`${id}-a`} value={f.address} onChange={set('address')} maxLength={300} rows={2} /></div>
      <div className="field"><label htmlFor={`${id}-p`}>{t('stBranchPhone', lang)}</label><input id={`${id}-p`} value={f.phone} onChange={set('phone')} inputMode="tel" maxLength={14} /></div>
      <div className="field"><label htmlFor={`${id}-x`}>{t('stPrefix', lang)}</label><input id={`${id}-x`} value={f.mrnPrefix} onChange={set('mrnPrefix')} maxLength={4} className="mono" /></div>
      <p className="muted small">{t('stPrefixHint', lang)}</p>
      <div className="field"><label htmlFor={`${id}-b`}>{t('stBeds', lang)}</label><input id={`${id}-b`} value={f.beds} onChange={set('beds')} inputMode="numeric" maxLength={3} /></div>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions">
        <button type="submit" className="btn primary">{t('stAddBranch', lang)}</button>
        <button type="button" className="btn ghost" onClick={() => setOpen(false)}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

function Departments({ lang, done, onChange }: { lang: Lang; done: boolean; onChange: () => void }) {
  const [list, setList] = useState<Department[] | null>(null);
  const [name, setName] = useState('');
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => listDepartments().then((r) => setList(r.data as Department[])).catch((e) => setErr(problem(e, lang))), [lang]);
  useEffect(() => { void load(); }, [load]);
  const add = async (e: FormEvent) => {
    e.preventDefault();
    if (name.trim().length < 2) { setErr(t('stErrDeptName', lang)); return; }
    setErr(null);
    try { await addDepartment({ name: name.trim() }); setName(''); void load(); onChange(); } catch (x) { setErr(problem(x, lang)); }
  };
  return (
    <section aria-labelledby={`${id}-h`} className="panel">
      <h3 id={`${id}-h`}>{done ? '✓ ' : ''}{t('stDepartments', lang)}</h3>
      <p className="muted small">{t('stDepartmentsHint', lang)}</p>
      <ul className="results" aria-label={t('stDepartments', lang)}>
        {list?.map((d) => (
          <li key={d.id} className="row-between">
            <span>{d.name}{!d.active && <span className="muted"> ({t('stClosed', lang)})</span>}<span className="muted small"> · {fill(t('stDoctorsIn', lang), { n: String(d.doctors) })}</span></span>
            <button type="button" className="btn ghost" onClick={() => void updateDepartment(d.id, { name: d.name, active: !d.active }).then(() => { void load(); onChange(); }).catch((x) => setErr(problem(x, lang)))}>
              {t(d.active ? 'stCloseDept' : 'stReopenDept', lang)}<span className="sr-only"> {d.name}</span></button>
          </li>
        ))}
      </ul>
      <form noValidate aria-label={t('stAddDept', lang)} onSubmit={(e) => void add(e)} className="mini-form">
        <div className="field"><label htmlFor={`${id}-n`}>{t('stDeptName', lang)}</label>
          <input id={`${id}-n`} value={name} onChange={(e) => setName(e.target.value)} maxLength={80} placeholder={t('stDeptExample', lang)} lang={lang} /></div>
        {err && <p role="alert" className="notice">{err}</p>}
        <div className="actions"><button type="submit" className="btn">{t('stAddDept', lang)}</button></div>
      </form>
    </section>
  );
}
