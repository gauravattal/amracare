// DEV-075 doctors' payouts (/payouts, handbook 9az): a month's payout lines and each doctor's total (PAYROLL_VIEW),
// closing a month that is over (PAYROLL_APPROVE: owners), and the payout rules (PAYOUT_MANAGE). Lines are written by
// the server as money reaches a bill or goes back; a closed month never changes.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  addPayoutRule, closePayoutMonth, getPayoutMonth, getPayoutSetting, listChargeItems, listDoctors, listPayoutDoctors, listPayoutMonths, listPayoutRules,
  listPayoutStatements, savePayoutDoctor, savePayoutSetting,
  type ChargeItem, type Doctor, type NewPayoutRuleChargeKind, type PayoutDoctor, type PayoutMonth, type PayoutMonthSummary, type PayoutRule,
  type PayoutSetting, type PayoutStatement,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { printHtml } from '../billing/Billing';
import { inr } from '../billing/billing';
import { t, type Key, type Lang } from '../i18n';
import { todayIst } from '../schedules/schedules';
import { KIND_KEY, KINDS, METHODS, monthName, monthOf, payoutProblem, percent, ruleText, scopeText, type Method } from './payouts';

type Msg = { ok: boolean; text: string } | null;

export function Payouts({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canView = permissions.includes('PAYROLL_VIEW');
  return (
    <div className="stack">
      {canView && <MonthView lang={lang} />}
      {permissions.includes('PAYOUT_MANAGE') && <Rules lang={lang} />}
      {permissions.includes('PAYOUT_MANAGE') && <TdsSetup lang={lang} />}
    </div>
  );
}

function MonthView({ lang }: { lang: Lang }) {
  const [months, setMonths] = useState<PayoutMonthSummary[]>([]);
  const [month, setMonth] = useState(monthOf(todayIst()));
  const [m, setM] = useState<PayoutMonth | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  const load = useCallback(async () => {
    try {
      const [a, b] = await Promise.all([listPayoutMonths(), getPayoutMonth(month)]);
      setMonths(a.data as PayoutMonthSummary[]); setM(b.data as PayoutMonth);
    } catch (x) { setMsg({ ok: false, text: payoutProblem(x, lang) }); }
  }, [month, lang]);
  useEffect(() => { void load(); }, [load]);
  const close = async () => {
    if (!m) return;
    try {
      setM((await closePayoutMonth(m.month, { total: m.total })).data as PayoutMonth);
      setMsg({ ok: true, text: fill(t('poClosedDone', lang), { month: monthName(m.month, lang) }) });
      setMonths((await listPayoutMonths()).data as PayoutMonthSummary[]);
    } catch (x) { setMsg({ ok: false, text: payoutProblem(x, lang) }); void load(); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('poMonthTitle', lang)}</h2>
      <p className="muted">{t('poMonthLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <div className="field"><label htmlFor={`${id}-m`}>{t('poMonth', lang)}</label>
        <select id={`${id}-m`} value={month} onChange={(e) => { setMonth(e.target.value); setMsg(null); }}>
          {months.map((x) => <option key={x.month} value={x.month}>{monthName(x.month, lang)} · {inr(x.total)}{x.closed ? ` · ${t('poClosed', lang)}` : ''}</option>)}
        </select></div>
      {m && <>
        <p>{m.closed
          ? <span className="pill">{fill(t('poClosedBy', lang), { name: m.closedName ?? '', date: (m.closedAt ?? '').slice(0, 10) })}</span>
          : <span className="pill">{t('poOpen', lang)}</span>}
          {' '}<strong>{fill(t('poMonthTotal', lang), { amount: inr(m.total) })}</strong></p>
        {m.canClose && (
          <div className="actions">
            <button type="button" className="btn" onClick={() => void close()}>{fill(t('poClose', lang), { month: monthName(m.month, lang), amount: inr(m.total) })}</button>
          </div>)}
        {m.closed && <StatementList key={m.month + String(m.closedAt)} lang={lang} month={m.month} />}
        {m.doctors.length === 0 ? <p className="muted">{t('poNoLines', lang)}</p> : <>
          <div className="table-wrap" tabIndex={0} role="region" aria-label={t('poByDoctor', lang)}><table className="table" aria-label={t('poByDoctor', lang)}>
            <thead><tr><th>{t('poDoctor', lang)}</th><th>{t('poLines', lang)}</th><th>{t('poEarned', lang)}</th><th>{t('poReversed', lang)}</th><th>{t('poNet', lang)}</th></tr></thead>
            <tbody>{m.doctors.map((d) => <tr key={d.doctorId}><td>{d.doctorName}</td><td>{d.lines}</td><td>{inr(d.earned)}</td><td>{inr(d.reversed)}</td><td><strong>{inr(d.net)}</strong></td></tr>)}</tbody>
          </table></div>
          <div className="table-wrap" tabIndex={0} role="region" aria-label={t('poLineList', lang)}><table className="table" aria-label={t('poLineList', lang)}>
            <thead><tr><th>{t('poDoctor', lang)}</th><th>{t('poBill', lang)}</th><th>{t('poCharge', lang)}</th><th>{t('poFull', lang)}</th><th>{t('poPaidOnBill', lang)}</th><th>{t('poAmount', lang)}</th><th>{t('poWhen', lang)}</th></tr></thead>
            <tbody>{m.lines.map((l) => (
              <tr key={l.id} className={l.amount.startsWith('-') ? 'warn' : undefined}><td>{l.doctorName}</td><td>{l.billNumber}</td><td>{l.description}</td><td>{inr(l.full)}</td>
                <td>{fill(t('poOfPayable', lang), { received: inr(l.received), payable: inr(l.payable) })}</td><td><strong>{inr(l.amount)}</strong></td><td>{l.createdAt.slice(0, 10)}</td></tr>))}
            </tbody>
          </table></div>
        </>}
      </>}
    </section>
  );
}

function Rules({ lang }: { lang: Lang }) {
  const today = todayIst();
  const [rules, setRules] = useState<PayoutRule[] | null>(null);
  const [doctors, setDoctors] = useState<Doctor[]>([]);
  const [items, setItems] = useState<ChargeItem[]>([]);
  const [f, setF] = useState({ doctor: '', scope: '', method: 'PERCENT' as Method, value: '', from: today, note: '' });
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  useEffect(() => {
    listPayoutRules().then((r) => setRules(r.data as PayoutRule[])).catch((x) => { setRules([]); setMsg({ ok: false, text: payoutProblem(x, lang) }); });
    listDoctors({}).then((r) => setDoctors((r.data as Doctor[]).filter((d) => d.active))).catch(() => setDoctors([]));
    listChargeItems({}).then((r) => setItems((r.data as ChargeItem[]).filter((i) => i.active))).catch(() => setItems([]));
  }, [lang]);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const pct = f.method === 'PERCENT' ? percent(f.value) : null;
    const amount = f.method === 'FIXED' || f.method === 'PER_VISIT' ? f.value.replace(/[₹,\s]/g, '') : null;
    if (f.method === 'PERCENT' && !pct) { setMsg({ ok: false, text: t('poErrPercent', lang) }); return; }
    if (amount !== null && !(/^\d{1,9}(\.\d{1,2})?$/.test(amount) && Number(amount) > 0)) { setMsg({ ok: false, text: t('poErrAmount', lang) }); return; }
    const [kind, value] = f.scope.split(':');
    try {
      const r = await addPayoutRule({
        doctorId: f.doctor || undefined, chargeKind: kind === 'kind' ? (value as NewPayoutRuleChargeKind) : undefined,
        chargeItemId: kind === 'item' ? value : undefined, method: f.method, percent: pct ?? undefined, amount: amount ?? undefined,
        effectiveFrom: f.from, note: f.note.trim() || undefined,
      });
      setRules(r.data as PayoutRule[]); setMsg({ ok: true, text: t('poRuleSaved', lang) }); setF({ ...f, value: '', note: '' });
    } catch (x) { setMsg({ ok: false, text: payoutProblem(x, lang) }); }
  };
  const valueLabel: Partial<Record<Method, Key>> = { PERCENT: 'poPercent', FIXED: 'poAmountUnit', PER_VISIT: 'poAmountVisit' };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('poRules', lang)}</h2>
      <p className="muted">{t('poRulesLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {rules && (rules.length === 0 ? <p className="muted">{t('poNoRules', lang)}</p> : (
        <ul className="note-versions" aria-label={t('poRules', lang)}>
          {rules.map((r) => (
            <li key={r.id}><span><strong>{scopeText(r, lang)}</strong> · {ruleText(r, lang)} · {fill(t('poFrom', lang), { date: r.effectiveFrom })}
              {r.current ? <> <span className="pill">{t('poCurrent', lang)}</span></> : r.effectiveFrom > today ? <> <span className="pill">{t('poLater', lang)}</span></> : null}
              {r.note ? ` — ${r.note}` : ''} · {r.createdName}</span></li>))}
        </ul>))}
      <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('poAddRule', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-d`}>{t('poDoctor', lang)}</label>
            <select id={`${id}-d`} value={f.doctor} onChange={(e) => setF({ ...f, doctor: e.target.value })}>
              <option value="">{t('poAnyDoctor', lang)}</option>
              {doctors.map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}
            </select></div>
          <div className="field"><label htmlFor={`${id}-s`}>{t('poFor', lang)}</label>
            <select id={`${id}-s`} value={f.scope} onChange={(e) => setF({ ...f, scope: e.target.value })}>
              <option value="">{t('poAllCharges', lang)}</option>
              <optgroup label={t('poKinds', lang)}>{KINDS.map((k) => <option key={k} value={`kind:${k}`}>{t(KIND_KEY[k], lang)}</option>)}</optgroup>
              <optgroup label={t('poOneCharge', lang)}>{items.map((i) => <option key={i.id} value={`item:${i.id}`}>{i.name}</option>)}</optgroup>
            </select></div>
          <div className="field"><label htmlFor={`${id}-mt`}>{t('poMethod', lang)}</label>
            <select id={`${id}-mt`} value={f.method} onChange={(e) => setF({ ...f, method: e.target.value as Method, value: '' })}>
              {METHODS.map((m) => <option key={m} value={m}>{t(`poM_${m}` as Key, lang)}</option>)}
            </select></div>
          {valueLabel[f.method] && <div className="field"><label htmlFor={`${id}-v`}>{t(valueLabel[f.method]!, lang)}</label>
            <input id={`${id}-v`} inputMode="decimal" value={f.value} onChange={(e) => setF({ ...f, value: e.target.value })} /></div>}
          <div className="field"><label htmlFor={`${id}-f`}>{t('poStarts', lang)}</label>
            <input id={`${id}-f`} type="date" min={today} value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-n`}>{t('poNote', lang)}</label>
            <input id={`${id}-n`} maxLength={200} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} /></div>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('poAddRule', lang)}</button></div>
      </form>
    </section>
  );
}

/** DEV-076: the doctors' statements of a closed month, with TDS, to print. */
function StatementList({ lang, month }: { lang: Lang; month: string }) {
  const [list, setList] = useState<PayoutStatement[] | null>(null);
  const [err, setErr] = useState('');
  useEffect(() => { listPayoutStatements(month).then((r) => setList(r.data as PayoutStatement[])).catch((x) => setErr(payoutProblem(x, lang))); }, [month, lang]);
  if (err) return <p role="alert" className="notice">{err}</p>;
  if (!list || list.length === 0) return null;
  return (
    <div className="table-wrap" tabIndex={0} role="region" aria-label={t('poStatements', lang)}><table className="table" aria-label={t('poStatements', lang)}>
      <thead><tr><th>{t('poDoctor', lang)}</th><th>{t('poEngagement', lang)}</th><th>{t('poEarned', lang)}</th><th>{t('poTds', lang)}</th>
        <th>{t('poPayable', lang)}</th><th>{t('poYearToDate', lang)}</th><th><span className="sr-only">{t('poPrint', lang)}</span></th></tr></thead>
      <tbody>{list.map((s) => (
        <tr key={s.id}><td>{s.doctorName}{s.pan ? <span className="small"> · {s.pan}</span> : null}</td>
          <td>{t(s.engagement === 'EMPLOYEE' ? 'poEmployee' : 'poVisiting', lang)}</td><td>{inr(s.earned)}</td>
          <td>{s.engagement === 'EMPLOYEE' ? t('poViaPayroll', lang) : `${inr(s.tds)} (${Number(s.tdsRate)}%${s.pan ? '' : `, ${t('poNoPan', lang)}`})`}</td>
          <td><strong>{inr(s.payable)}</strong>{s.carriedOut !== '0.00' ? <span className="small"> · {fill(t('poCarried', lang), { amount: inr(s.carriedOut) })}</span> : null}</td>
          <td>{fill(t('poYearFigures', lang), { year: s.taxYear, fees: inr(s.yearEarned), tds: inr(s.yearTds) })}</td>
          <td><button type="button" className="btn ghost" onClick={() => void printHtml(`/api/payout-statements/${s.id}/print`).catch((x) => setErr(payoutProblem(x, lang)))}>
            {fill(t('poPrintFor', lang), { name: s.doctorName })}</button></td></tr>))}
      </tbody>
    </table></div>
  );
}

/** DEV-076: who is a visiting consultant (TDS) or salaried (payroll), their PAN, and the TDS rates and threshold. */
function TdsSetup({ lang }: { lang: Lang }) {
  const [docs, setDocs] = useState<PayoutDoctor[]>([]);
  const [s, setS] = useState<PayoutSetting | null>(null);
  const [f, setF] = useState({ rate: '', noPan: '', threshold: '' });
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  useEffect(() => {
    listPayoutDoctors().then((r) => setDocs(r.data as PayoutDoctor[])).catch(() => setDocs([]));
    getPayoutSetting().then((r) => { const v = r.data as PayoutSetting; setS(v); setF({ rate: String(Number(v.tdsRate)), noPan: String(Number(v.noPanRate)), threshold: v.threshold }); })
      .catch(() => setS(null));
  }, []);
  const saveDoctor = async (d: PayoutDoctor, engagement: PayoutDoctor['engagement'], pan: string) => {
    const p = pan.trim().toUpperCase();
    if (p && !/^[A-Z]{5}[0-9]{4}[A-Z]$/.test(p)) { setMsg({ ok: false, text: t('poErrPan', lang) }); return; }
    try {
      setDocs((await savePayoutDoctor(d.doctorId, { engagement, pan: p || undefined, version: d.version })).data as PayoutDoctor[]);
      setMsg({ ok: true, text: fill(t('poDoctorSaved', lang), { name: d.doctorName }) });
    } catch (x) { setMsg({ ok: false, text: payoutProblem(x, lang) }); }
  };
  const saveSetting = async (e: FormEvent) => {
    e.preventDefault();
    if (!s) return;
    const rate = percent(f.rate), noPan = percent(f.noPan), threshold = f.threshold.replace(/[₹,\s]/g, '');
    if (!rate || !noPan) { setMsg({ ok: false, text: t('poErrPercent', lang) }); return; }
    if (!/^\d{1,9}(\.\d{1,2})?$/.test(threshold)) { setMsg({ ok: false, text: t('poErrAmount', lang) }); return; }
    try { setS((await savePayoutSetting({ tdsRate: rate, noPanRate: noPan, threshold, version: s.version })).data as PayoutSetting); setMsg({ ok: true, text: t('saved', lang) }); }
    catch (x) { setMsg({ ok: false, text: payoutProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('poTdsTitle', lang)}</h2>
      <p className="muted">{t('poTdsLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {docs.length > 0 && (
        <ul className="note-versions" aria-label={t('poDoctorsTds', lang)}>
          {docs.map((d) => <DoctorRow key={d.doctorId + d.version} lang={lang} d={d} onSave={saveDoctor} />)}
        </ul>)}
      {s && (
        <form className="stack lab-form" noValidate onSubmit={(e) => void saveSetting(e)} aria-label={t('poTdsSettings', lang)}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-r`}>{t('poRate', lang)}</label><input id={`${id}-r`} inputMode="decimal" value={f.rate} onChange={(e) => setF({ ...f, rate: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-n`}>{t('poRateNoPan', lang)}</label><input id={`${id}-n`} inputMode="decimal" value={f.noPan} onChange={(e) => setF({ ...f, noPan: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-t`}>{t('poThreshold', lang)}</label><input id={`${id}-t`} inputMode="decimal" value={f.threshold} onChange={(e) => setF({ ...f, threshold: e.target.value })} /></div>
          </div>
          <div className="actions"><button type="submit" className="btn">{t('poSaveTds', lang)}</button></div>
        </form>)}
    </section>
  );
}

function DoctorRow({ lang, d, onSave }: { lang: Lang; d: PayoutDoctor; onSave: (d: PayoutDoctor, e: PayoutDoctor['engagement'], pan: string) => Promise<void> }) {
  const [engagement, setEngagement] = useState(d.engagement);
  const [pan, setPan] = useState(d.pan ?? '');
  const id = useId();
  return (
    <li><span><strong>{d.doctorName}</strong></span>
      <div className="field inline"><label htmlFor={`${id}-e`}>{fill(t('poEngagementOf', lang), { name: d.doctorName })}</label>
        <select id={`${id}-e`} value={engagement} onChange={(e) => setEngagement(e.target.value as PayoutDoctor['engagement'])}>
          <option value="VISITING">{t('poVisiting', lang)}</option><option value="EMPLOYEE">{t('poEmployee', lang)}</option>
        </select></div>
      <div className="field inline"><label htmlFor={`${id}-p`}>{fill(t('poPanOf', lang), { name: d.doctorName })}</label>
        <input id={`${id}-p`} maxLength={10} value={pan} onChange={(e) => setPan(e.target.value)} /></div>
      <button type="button" className="btn ghost" onClick={() => void onSave(d, engagement, pan)}>{fill(t('poSaveDoctor', lang), { name: d.doctorName })}</button>
    </li>
  );
}
