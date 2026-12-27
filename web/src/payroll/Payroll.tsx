// DEV-079 payroll (/payroll, handbook 9bd): each person's payroll details and salary, a month's payroll prepared as a
// draft (PAYROLL_VIEW) and approved or discarded by the owner (PAYROLL_APPROVE), which sends payslips on WhatsApp.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  addSalary, approvePayroll, discardPayroll, getPayrollSetting, listPayrollRuns, listPayrollStaff, preparePayroll, savePayrollSetting, savePayrollStaff,
  type PayrollRun, type PayrollSetting, type PayrollStaff,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { inr } from '../billing/billing';
import { t, type Lang } from '../i18n';
import { todayIst } from '../schedules/schedules';
import { lastMonth, monthName, payrollProblem } from './payroll';

type Msg = { ok: boolean; text: string } | null;

export function Payroll({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const owner = permissions.includes('PAYROLL_APPROVE');
  const [msg, setMsg] = useState<Msg>(null);
  const [stamp, setStamp] = useState(0);
  const ok = (text: string) => { setMsg({ ok: true, text }); setStamp((x) => x + 1); };
  const fail = (x: unknown) => setMsg({ ok: false, text: payrollProblem(x, lang) });
  return (
    <div className="stack">
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <Runs lang={lang} owner={owner} stamp={stamp} onOk={ok} onFail={fail} />
      <People lang={lang} stamp={stamp} onOk={ok} onFail={fail} />
      <Rules lang={lang} owner={owner} onOk={ok} onFail={fail} />
    </div>
  );
}

function Runs({ lang, owner, stamp, onOk, onFail }: { lang: Lang; owner: boolean; stamp: number; onOk: (t: string) => void; onFail: (x: unknown) => void }) {
  const [runs, setRuns] = useState<PayrollRun[]>([]);
  const [month, setMonth] = useState(lastMonth(todayIst()));
  const id = useId();
  useEffect(() => { listPayrollRuns().then((r) => setRuns(r.data as PayrollRun[])).catch(() => setRuns([])); }, [stamp]);
  const prepare = async (e: FormEvent) => {
    e.preventDefault();
    try { await preparePayroll({ month }); onOk(fill(t('pyPrepared', lang), { month: monthName(month, lang) })); } catch (x) { onFail(x); }
  };
  const act = async (f: () => Promise<unknown>, text: string) => { try { await f(); onOk(text); } catch (x) { onFail(x); } };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pyRuns', lang)}</h2>
      <form className="rx-grid" noValidate onSubmit={(e) => void prepare(e)} aria-label={t('pyPrepare', lang)}>
        <div className="field"><label htmlFor={`${id}-m`}>{t('poMonth', lang)}</label><input id={`${id}-m`} type="month" value={month} onChange={(e) => setMonth(e.target.value)} /></div>
        <div className="actions"><button type="submit" className="btn">{t('pyPrepare', lang)}</button></div>
      </form>
      {runs.filter((r) => r.status !== 'DISCARDED').map((r) => (
        <div key={r.id} className="stack" role="region" aria-label={fill(t('pyRunOf', lang), { month: monthName(r.month, lang) })}>
          <p><strong>{monthName(r.month, lang)}</strong> · <span className="pill">{t(r.status === 'DRAFT' ? 'pyDraft' : 'pyApproved', lang)}</span> ·
            {' '}{fill(t('pyTotals', lang), { gross: inr(r.gross), net: inr(r.net) })} · {t(r.proration === 'CALENDAR' ? 'pyCalendar' : 'pyFixed30', lang)}
            {r.decidedName ? ` · ${r.decidedName}` : ''}</p>
          {r.skipped.length > 0 && <p className="notice">{fill(t('pySkipped', lang), { names: r.skipped.join(', ') })}</p>}
          <div className="table-wrap" tabIndex={0}><table className="table" aria-label={fill(t('pySlipsOf', lang), { month: monthName(r.month, lang) })}>
            <thead><tr><th>{t('roPerson', lang)}</th><th>{t('pyDays', lang)}</th><th>{t('pyGross', lang)}</th><th>{t('pyPf', lang)}</th><th>{t('pyEsi', lang)}</th>
              <th>{t('pyPt', lang)}</th><th>{t('pyTds', lang)}</th><th>{t('pyNet', lang)}</th></tr></thead>
            <tbody>{r.payslips.map((p) => <tr key={p.id}><td>{p.name}</td><td>{p.payableDays}/{p.divisor}</td><td>{inr(p.gross)}</td><td>{inr(p.pf)}</td>
              <td>{inr(p.esi)}</td><td>{inr(p.pt)}</td><td>{inr(p.tds)}</td><td><strong>{inr(p.net)}</strong></td></tr>)}</tbody>
          </table></div>
          {owner && r.status === 'DRAFT' && (
            <div className="actions">
              <button type="button" className="btn primary" onClick={() => void act(() => approvePayroll(r.id), fill(t('pyApprovedDone', lang), { month: monthName(r.month, lang) }))}>
                {fill(t('pyApprove', lang), { month: monthName(r.month, lang) })}</button>
              <button type="button" className="btn ghost" onClick={() => void act(() => discardPayroll(r.id), t('pyDiscarded', lang))}>{fill(t('pyDiscard', lang), { month: monthName(r.month, lang) })}</button>
            </div>)}
        </div>))}
    </section>
  );
}

function People({ lang, stamp, onOk, onFail }: { lang: Lang; stamp: number; onOk: (t: string) => void; onFail: (x: unknown) => void }) {
  const [people, setPeople] = useState<PayrollStaff[]>([]);
  const [open, setOpen] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => { listPayrollStaff().then((r) => setPeople(r.data as PayrollStaff[])).catch(() => setPeople([])); }, []);
  useEffect(load, [load, stamp]);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pyPeople', lang)}</h2>
      <ul className="note-versions" aria-label={t('pyPeople', lang)}>
        {people.map((p) => (
          <li key={p.staffId} className="stack">
            <span><strong>{p.name}</strong> · {p.joinedOn ? fill(t('pyJoined', lang), { date: p.joinedOn }) : t('pyNoDetails', lang)}{p.leftOn ? ` · ${fill(t('pyLeft', lang), { date: p.leftOn })}` : ''}
              {' · '}{p.basic ? fill(t('pySalaryLine', lang), { basic: inr(p.basic), hra: inr(p.hra ?? '0'), other: inr(p.other ?? '0') }) : t('pyNoSalary', lang)}</span>
            <button type="button" className="btn ghost" onClick={() => setOpen(open === p.staffId ? null : p.staffId)}>{fill(t('pyEdit', lang), { name: p.name })}</button>
            {open === p.staffId && <PersonForm key={p.staffId + p.version} lang={lang} p={p} onOk={(x) => { onOk(x); load(); }} onFail={onFail} />}
          </li>))}
      </ul>
    </section>
  );
}

function PersonForm({ lang, p, onOk, onFail }: { lang: Lang; p: PayrollStaff; onOk: (t: string) => void; onFail: (x: unknown) => void }) {
  const [f, setF] = useState({ sex: p.sex ?? 'FEMALE', joined: p.joinedOn ?? '', left: p.leftOn ?? '', pan: p.pan ?? '', uan: p.uan ?? '' });
  const [s, setS] = useState({ from: todayIst().slice(0, 7), basic: '', hra: '0', other: '0' });
  const id = useId();
  const saveDetails = async (e: FormEvent) => {
    e.preventDefault();
    try {
      await savePayrollStaff(p.staffId, { sex: f.sex, joinedOn: f.joined, leftOn: f.left || undefined, pan: f.pan.trim().toUpperCase() || undefined, uan: f.uan.trim() || undefined, version: p.version });
      onOk(fill(t('poDoctorSaved', lang), { name: p.name }));
    } catch (x) { onFail(x); }
  };
  const saveSalary = async (e: FormEvent) => {
    e.preventDefault();
    try { await addSalary(p.staffId, { from: s.from, basic: s.basic.replace(/[₹,\s]/g, ''), hra: s.hra.replace(/[₹,\s]/g, '') || '0', other: s.other.replace(/[₹,\s]/g, '') || '0' }); onOk(t('pySalarySaved', lang)); }
    catch (x) { onFail(x); }
  };
  return (
    <div className="stack">
      <form className="stack lab-form" noValidate onSubmit={(e) => void saveDetails(e)} aria-label={fill(t('pyDetailsOf', lang), { name: p.name })}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-s`}>{t('pySex', lang)}</label><select id={`${id}-s`} value={f.sex} onChange={(e) => setF({ ...f, sex: e.target.value })}>
            <option value="FEMALE">{t('pyFemale', lang)}</option><option value="MALE">{t('pyMale', lang)}</option></select></div>
          <div className="field"><label htmlFor={`${id}-j`}>{t('pyJoinedOn', lang)}</label><input id={`${id}-j`} type="date" value={f.joined} onChange={(e) => setF({ ...f, joined: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-l`}>{t('pyLeftOn', lang)}</label><input id={`${id}-l`} type="date" value={f.left} onChange={(e) => setF({ ...f, left: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-p`}>PAN</label><input id={`${id}-p`} maxLength={10} value={f.pan} onChange={(e) => setF({ ...f, pan: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-u`}>UAN</label><input id={`${id}-u`} inputMode="numeric" maxLength={12} value={f.uan} onChange={(e) => setF({ ...f, uan: e.target.value })} /></div>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('pySaveDetails', lang)}</button></div>
      </form>
      <form className="stack lab-form" noValidate onSubmit={(e) => void saveSalary(e)} aria-label={fill(t('pySalaryOf', lang), { name: p.name })}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-f`}>{t('pyFrom', lang)}</label><input id={`${id}-f`} type="month" value={s.from} onChange={(e) => setS({ ...s, from: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-b`}>{t('pyBasic', lang)}</label><input id={`${id}-b`} inputMode="decimal" value={s.basic} onChange={(e) => setS({ ...s, basic: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-h`}>{t('pyHra', lang)}</label><input id={`${id}-h`} inputMode="decimal" value={s.hra} onChange={(e) => setS({ ...s, hra: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-o`}>{t('pyOther', lang)}</label><input id={`${id}-o`} inputMode="decimal" value={s.other} onChange={(e) => setS({ ...s, other: e.target.value })} /></div>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('pySaveSalary', lang)}</button></div>
      </form>
    </div>
  );
}

function Rules({ lang, owner, onOk, onFail }: { lang: Lang; owner: boolean; onOk: (t: string) => void; onFail: (x: unknown) => void }) {
  const [s, setS] = useState<PayrollSetting | null>(null);
  const id = useId();
  useEffect(() => { getPayrollSetting().then((r) => setS(r.data as PayrollSetting)).catch(() => setS(null)); }, []);
  if (!s) return null;
  const save = async (e: FormEvent) => {
    e.preventDefault();
    try { setS((await savePayrollSetting(s)).data as PayrollSetting); onOk(t('saved', lang)); } catch (x) { onFail(x); }
  };
  const box = (k: 'pf' | 'esi' | 'pt' | 'tds', label: string) => (
    <label className="choice"><input type="checkbox" disabled={!owner} checked={s[k]} onChange={(e) => setS({ ...s, [k]: e.target.checked })} /> {label}</label>);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pyRules', lang)}</h2>
      <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('pyRules', lang)}>
        <div className="field"><label htmlFor={`${id}-p`}>{t('pyProration', lang)}</label>
          <select id={`${id}-p`} disabled={!owner} value={s.proration} onChange={(e) => setS({ ...s, proration: e.target.value as PayrollSetting['proration'] })}>
            <option value="CALENDAR">{t('pyCalendar', lang)}</option><option value="FIXED_30">{t('pyFixed30', lang)}</option></select></div>
        {box('pf', t('pyPfRule', lang))}{box('esi', t('pyEsiRule', lang))}{box('pt', t('pyPtRule', lang))}{box('tds', t('pyTdsRule', lang))}
        {owner && <div className="actions"><button type="submit" className="btn">{t('pySaveRules', lang)}</button></div>}
      </form>
    </section>
  );
}
