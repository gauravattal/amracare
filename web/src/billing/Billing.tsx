// DEV-040 the Billing screen (/billing), handbook 9w: start a bill for a patient, add charges and medicines given,
// see each line's GST and the summary per rate with one round-off (EC-44, EC-45), finalise for a number, print, and
// cancel a final bill (BILL_CANCEL). DEV-041: payments, receipts and refunds on final bills (PaymentsPanel).
// Admins keep the charge master here (SETTINGS_MANAGE).
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { apiBlob } from '../api/client';
import {
  addBillCharge, addBillMedicines, addChargeItem, addStarterCharges, cancelBill, finaliseBill, getBill, listBills, listChargeItems,
  listDoctors, listUnbilledMedicines, removeBillLine, searchPatients, startBill, updateChargeItem,
  type Bill, type Doctor, type ChargeItem, type ChargeItemKind as ChargeKind, type PatientSummary, type ChargeItemTaxCategory as TaxCategory, type Unbilled,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { billingProblem, inr, lineTotal, TAX_CATEGORIES } from './billing';
import { PaymentsPanel } from './PaymentsPanel';
import { AccountPanel, Approvals, BillingSettingsForm } from './AccountPanel';

export async function printHtml(url: string) {
  const blob = await apiBlob(url);
  const href = URL.createObjectURL(new Blob([blob], { type: 'text/html' }));
  const w = window.open(href, '_blank');
  if (w) w.addEventListener('load', () => w.print(), { once: true });
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
}

export function Billing({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canCreate = permissions.includes('BILL_CREATE');
  const canAccount = ['PAYMENT_COLLECT', 'BILL_CANCEL'].some((p) => permissions.includes(p));
  const [open, setOpen] = useState<Bill | null>(null);
  const [account, setAccount] = useState<string | null>(null);   // DEV-042: a patient's account
  const [stamp, setStamp] = useState(0);
  const home = !open && !account;
  return (
    <>
      {home && (canCreate || canAccount) && <NewBill lang={lang} canCreate={canCreate} canAccount={canAccount} onStarted={setOpen} onAccount={setAccount} />}
      {home && <Approvals lang={lang} permissions={permissions} />}
      {account && <AccountPanel lang={lang} patientId={account} permissions={permissions} onClose={() => { setAccount(null); setStamp((n) => n + 1); }} />}
      {open && <BillEditor lang={lang} bill={open} permissions={permissions} onChange={setOpen} onClose={() => { setOpen(null); setStamp((n) => n + 1); }} />}
      {home && <RecentBills lang={lang} stamp={stamp} onOpen={setOpen} />}
      {permissions.includes('SETTINGS_MANAGE') && home && <Charges lang={lang} />}
      {permissions.includes('SETTINGS_MANAGE') && home && <BillingSettingsForm lang={lang} />}
    </>
  );
}

function NewBill({ lang, canCreate, canAccount, onStarted, onAccount }: { lang: Lang; canCreate: boolean; canAccount: boolean; onStarted: (b: Bill) => void;
  onAccount: (patientId: string) => void }) {
  const [q, setQ] = useState('');
  const [found, setFound] = useState<PatientSummary[]>([]);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  useEffect(() => {
    if (q.trim().length < 2) { setFound([]); return; }
    const h = setTimeout(() => { searchPatients({ q: q.trim(), limit: 10 }).then((r) => setFound(r.data as PatientSummary[])).catch(() => setFound([])); }, 250);
    return () => clearTimeout(h);
  }, [q]);
  const start = async (p: PatientSummary) => {
    setError(null);
    try { onStarted((await startBill({ patientId: p.id })).data as Bill); } catch (x) { setError(billingProblem(x, lang)); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t(canCreate ? 'blNew' : 'acFind', lang)}</h2>
      <div className="field"><label htmlFor={`${id}-q`}>{t('blFindPatient', lang)}</label><input id={`${id}-q`} type="search" autoComplete="off" value={q} onChange={(e) => setQ(e.target.value)} /></div>
      {found.length > 0 && <ul className="results" aria-label={t('blFindPatient', lang)}>
        {found.map((p) => <li key={p.id}><span><strong>{p.fullName}</strong> · {p.number}{p.phone ? ` · ${p.phone}` : ''}</span>
          <span className="actions">
            {canCreate && <button type="button" className="btn" onClick={() => void start(p)}>{fill(t('blStartFor', lang), { name: p.fullName })}</button>}
            {canAccount && <button type="button" className="btn ghost" onClick={() => onAccount(p.id)}>{fill(t('acOpen', lang), { name: p.fullName })}</button>}
          </span></li>)}
      </ul>}
      {error && <p role="alert" className="notice">{error}</p>}
    </section>
  );
}

const STATUS: Record<string, Key> = { DRAFT: 'blDraft', FINAL: 'blFinal', CANCELLED: 'blCancelled' };

function BillEditor({ lang, bill, permissions, onChange, onClose }: { lang: Lang; bill: Bill; permissions: readonly string[]; onChange: (b: Bill) => void; onClose: () => void }) {
  const draft = bill.status === 'DRAFT';
  const [error, setError] = useState<string | null>(null);
  const [reason, setReason] = useState('');
  const id = useId();
  const run = async (f: () => Promise<{ data: unknown }>) => {
    setError(null);
    try { onChange((await f()).data as Bill); } catch (x) { setError(billingProblem(x, lang)); }
  };
  const title = bill.number ? fill(t('blTitleNumber', lang), { number: bill.number }) : t('blTitleDraft', lang);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{title}</h2>
      <p><strong>{bill.patientName}</strong>{bill.patientNumber ? ` · ${bill.patientNumber}` : ''} · <span className={draft ? 'pill warn' : bill.status === 'CANCELLED' ? 'flag critical' : 'pill'}>{t(STATUS[bill.status], lang)}</span>
        {bill.cancelReason ? ` · ${bill.cancelReason}` : ''}</p>
      {bill.lines.length === 0 ? <p className="muted">{t('blNoLines', lang)}</p> : (
        <table className="count-table bill-table">
          <caption className="sr-only">{t('blLines', lang)}</caption>
          <thead><tr><th scope="col">{t('blItem', lang)}</th><th scope="col">{t('blQty', lang)}</th><th scope="col">{t('blRate', lang)}</th><th scope="col">{t('blDisc', lang)}</th>
            <th scope="col">{t('blGst', lang)}</th><th scope="col">{t('blAmount', lang)}</th>{draft && <th scope="col"><span className="sr-only">{t('blRemove', lang)}</span></th>}</tr></thead>
          <tbody>{bill.lines.map((l) => (
            <tr key={l.id}><th scope="row">{l.description}{l.doctorName ? <span className="small"> · {l.doctorName}</span> : null}</th><td>{l.qty}</td><td>{l.unitPrice}</td><td>{l.discount}</td><td>{l.taxRate}%</td><td>{l.amount}</td>
              {draft && <td><button type="button" className="btn ghost" aria-label={`${t('blRemove', lang)}: ${l.description}`}
                onClick={() => void run(() => removeBillLine(bill.id, l.id, { version: bill.version }))}>{t('blRemove', lang)}</button></td>}</tr>
          ))}</tbody>
        </table>
      )}
      {bill.taxSummary.length > 0 && (
        <table className="count-table bill-table">
          <caption>{t('blTaxSummary', lang)}</caption>
          <thead><tr><th scope="col">{t('blGst', lang)}</th><th scope="col">{t('blTaxable', lang)}</th><th scope="col">CGST</th><th scope="col">SGST</th><th scope="col">{t('blAmount', lang)}</th></tr></thead>
          <tbody>{bill.taxSummary.map((r) => <tr key={r.rate}><th scope="row">{r.rate}%</th><td>{r.taxable}</td><td>{r.cgst}</td><td>{r.sgst}</td><td>{r.amount}</td></tr>)}</tbody>
        </table>
      )}
      <p className="bill-total" role="status">{fill(t('blTotals', lang), { total: bill.total, round: bill.roundOff, payable: bill.payable })}</p>
      {draft && permissions.includes('BILL_CREATE') && <>
        <AddCharge lang={lang} bill={bill} canDiscount={permissions.includes('BILL_DISCOUNT')} run={run} />
        <AddMedicines lang={lang} bill={bill} run={run} />
      </>}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        {draft && permissions.includes('BILL_CREATE') && <button type="button" className="btn primary" onClick={() => void run(() => finaliseBill(bill.id, { version: bill.version }))}>{t('blFinalise', lang)}</button>}
        <button type="button" className="btn" onClick={() => void printHtml(`/api/bills/${bill.id}/print`).catch((x) => setError(billingProblem(x, lang)))}>{t('blPrint', lang)}</button>
        <button type="button" className="btn ghost" onClick={onClose}>{t('blBack', lang)}</button>
      </div>
      {bill.status === 'FINAL' && permissions.includes('BILL_CANCEL') && (
        <div className="actions">
          <div className="field inline"><label htmlFor={`${id}-r`}>{t('blCancelReason', lang)}</label><input id={`${id}-r`} value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></div>
          <button type="button" className="btn ghost" onClick={() => {
            if (!reason.trim()) { setError(t('errReasonNeeded', lang)); return; }
            void run(() => cancelBill(bill.id, { reason: reason.trim(), version: bill.version }));
          }}>{fill(t('blCancel', lang), { number: bill.number ?? '' })}</button>
        </div>
      )}
      {/* below the bill's own buttons, so they do not move while payments load */}
      {!draft && bill.number && ['PAYMENT_COLLECT', 'BILL_CANCEL'].some((p) => permissions.includes(p)) && <PaymentsPanel lang={lang} bill={bill} permissions={permissions} />}
    </section>
  );
}

export function AddCharge({ lang, bill, canDiscount, run }: { lang: Lang; bill: Bill; canDiscount: boolean; run: (f: () => Promise<{ data: unknown }>) => Promise<void> }) {
  const [items, setItems] = useState<ChargeItem[]>([]);
  const [doctors, setDoctors] = useState<Doctor[]>([]);
  const [f, setF] = useState({ id: '', qty: '1', discount: '', doctor: '' });
  const id = useId();
  useEffect(() => { listChargeItems({}).then((r) => setItems(r.data as ChargeItem[])).catch(() => setItems([])); }, []);
  // DEV-075: the doctor who earns the line, for payouts
  useEffect(() => { listDoctors({}).then((r) => setDoctors((r.data as Doctor[]).filter((d) => d.active))).catch(() => setDoctors([])); }, []);
  const chosen = items.find((i) => i.id === f.id);
  const preview = chosen ? lineTotal(Number(f.qty), chosen.price, f.discount) : null;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!chosen || preview === null) return;
    void run(() => addBillCharge(bill.id, { chargeItemId: chosen.id, qty: Number(f.qty), discount: f.discount.trim() || undefined, version: bill.version,
      doctorId: f.doctor || undefined }))
      .then(() => setF({ id: '', qty: '1', discount: '', doctor: '' }));
  };
  return (
    <form className="stack lab-form" noValidate onSubmit={submit} aria-label={t('blAddCharge', lang)}>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-c`}>{t('blCharge', lang)}</label>
          <select id={`${id}-c`} value={f.id} onChange={(e) => setF({ ...f, id: e.target.value })}>
            <option value="">{t('blChoose', lang)}</option>
            {items.map((i) => <option key={i.id} value={i.id}>{i.name} · {inr(i.price)}{i.taxCategory !== 'EXEMPT' ? ` · ${t(`blTax${i.taxCategory}` as Key, lang)}` : ''}</option>)}
          </select></div>
        <div className="field"><label htmlFor={`${id}-q`}>{t('blQty', lang)}</label><input id={`${id}-q`} inputMode="numeric" value={f.qty} onChange={(e) => setF({ ...f, qty: e.target.value })} /></div>
        {doctors.length > 0 && <div className="field"><label htmlFor={`${id}-dr`}>{t('blDoctor', lang)}</label>
          <select id={`${id}-dr`} value={f.doctor} onChange={(e) => setF({ ...f, doctor: e.target.value })}>
            <option value="">{t('blNoDoctor', lang)}</option>
            {doctors.map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}
          </select></div>}
        {canDiscount && <div className="field"><label htmlFor={`${id}-d`}>{t('blDiscount', lang)}</label><input id={`${id}-d`} inputMode="decimal" value={f.discount} onChange={(e) => setF({ ...f, discount: e.target.value })} /></div>}
      </div>
      {chosen && <p className="small">{preview === null ? t('blErrDiscount', lang) : fill(t('blLinePreview', lang), { amount: preview })}</p>}
      <div className="actions"><button type="submit" className="btn" disabled={!chosen || preview === null}>{t('blAddCharge', lang)}</button></div>
    </form>
  );
}

function AddMedicines({ lang, bill, run }: { lang: Lang; bill: Bill; run: (f: () => Promise<{ data: unknown }>) => Promise<void> }) {
  const [list, setList] = useState<Unbilled[]>([]);
  const [picked, setPicked] = useState<string[]>([]);
  const id = useId();
  const load = useCallback(() => { listUnbilledMedicines({ patientId: bill.patientId }).then((r) => setList(r.data as Unbilled[])).catch(() => setList([])); }, [bill.patientId]);
  useEffect(load, [load, bill.version]);
  if (list.length === 0) return null;
  return (
    <fieldset className="calc">
      <legend>{t('blMedicines', lang)}</legend>
      {list.map((m) => (
        <label key={m.dispensationLineId} className="choice">
          <input type="checkbox" checked={picked.includes(m.dispensationLineId)}
            onChange={(e) => setPicked(e.target.checked ? [...picked, m.dispensationLineId] : picked.filter((x) => x !== m.dispensationLineId))} />
          {' '}{fill(t('blMedLine', lang), { item: m.itemName, batch: m.batchNo, qty: m.qty, unit: m.unit, price: m.price, gst: m.gstRate, number: m.dispensationNumber })}
        </label>
      ))}
      <div className="actions"><button type="button" className="btn" id={`${id}-a`} disabled={picked.length === 0}
        onClick={() => void run(() => addBillMedicines(bill.id, { dispensationLineIds: picked, version: bill.version })).then(() => setPicked([]))}>{t('blAddMedicines', lang)}</button></div>
    </fieldset>
  );
}

function RecentBills({ lang, stamp, onOpen }: { lang: Lang; stamp: number; onOpen: (b: Bill) => void }) {
  const [list, setList] = useState<Bill[] | null>(null);
  const id = useId();
  useEffect(() => { listBills({}).then((r) => setList(r.data as Bill[])).catch(() => setList([])); }, [stamp]);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('blRecent', lang)}</h2>
      {list === null ? null : list.length === 0 ? <p className="muted">{t('blNone', lang)}</p> : (
        <ul className="results" aria-labelledby={`${id}-h`}>
          {list.map((b) => (
            <li key={b.id}>
              <span><strong>{b.number ?? t('blDraft', lang)}</strong> · {b.patientName} · {inr(b.payable)} <span className={b.status === 'CANCELLED' ? 'flag critical' : 'pill'}>{t(STATUS[b.status], lang)}</span></span>
              <button type="button" className="btn ghost" aria-label={`${t('nOpen', lang)}: ${b.number ?? t('blDraft', lang)} ${b.patientName}`}
                onClick={() => void getBill(b.id).then((r) => onOpen(r.data as Bill))}>{t('nOpen', lang)}</button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

const KINDS: readonly ChargeKind[] = ['CONSULTATION', 'PROCEDURE', 'LAB', 'ROOM', 'OTHER'];

function Charges({ lang }: { lang: Lang }) {
  const [list, setList] = useState<ChargeItem[] | null>(null);
  const [f, setF] = useState({ code: '', name: '', kind: 'PROCEDURE' as ChargeKind, price: '', tax: 'EXEMPT' as TaxCategory, sac: '' });
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  const load = useCallback(() => { listChargeItems({ includeInactive: true }).then((r) => setList(r.data as ChargeItem[])).catch(() => setList([])); }, []);
  useEffect(load, [load]);
  const run = async (fn: () => Promise<unknown>, ok?: string) => {
    setMsg(null);
    try { await fn(); load(); if (ok) setMsg({ ok: true, text: ok }); } catch (x) { setMsg({ ok: false, text: billingProblem(x, lang) }); }
  };
  const add = (e: FormEvent) => {
    e.preventDefault();
    if (!/^[A-Za-z0-9-]{2,20}$/.test(f.code.trim()) || !f.name.trim() || lineTotal(1, f.price, '') === null || (f.sac && !/^\d{4,8}$/.test(f.sac))) {
      setMsg({ ok: false, text: t('blChargeInput', lang) }); return;
    }
    void run(() => addChargeItem({ code: f.code.trim(), name: f.name.trim(), kind: f.kind, price: f.price.trim(), taxCategory: f.tax, sacCode: f.sac || undefined }), t('savedChanges', lang))
      .then(() => setF({ ...f, code: '', name: '', price: '', sac: '' }));
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('blCharges', lang)}</h2>
      <p className="muted small">{t('blChargesNote', lang)}</p>
      <div className="actions"><button type="button" className="btn" onClick={() => void run(() => addStarterCharges(), t('blStarterAdded', lang))}>{t('blStarter', lang)}</button></div>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <ul className="results" aria-labelledby={`${id}-h`}>
        {(list ?? []).map((c) => (
          <li key={c.id}>
            <span><strong>{c.name}</strong> <span className="muted small">{c.code} · {t(`blKind${c.kind}` as Key, lang)} · {inr(c.price)} · {t(`blTax${c.taxCategory}` as Key, lang)}{c.sacCode ? ` · SAC ${c.sacCode}` : ''}</span>
              {!c.active && <span className="pill">{t('blOff', lang)}</span>}</span>
            <button type="button" className="btn ghost" aria-label={`${t(c.active ? 'labTestOff' : 'labTestOn', lang)}: ${c.name}`}
              onClick={() => void run(() => updateChargeItem(c.id, { code: c.code, name: c.name, kind: c.kind, price: c.price, taxCategory: c.taxCategory, sacCode: c.sacCode ?? undefined, active: !c.active, version: c.version }))}>
              {t(c.active ? 'labTestOff' : 'labTestOn', lang)}</button>
          </li>
        ))}
      </ul>
      <form className="stack" noValidate onSubmit={add} aria-label={t('blAddChargeItem', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-code`}>{t('blCode', lang)}</label><input id={`${id}-code`} value={f.code} maxLength={20} onChange={(e) => setF({ ...f, code: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-name`}>{t('stName', lang)}</label><input id={`${id}-name`} value={f.name} maxLength={120} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-kind`}>{t('blKind', lang)}</label>
            <select id={`${id}-kind`} value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as ChargeKind })}>{KINDS.map((k) => <option key={k} value={k}>{t(`blKind${k}` as Key, lang)}</option>)}</select></div>
          <div className="field"><label htmlFor={`${id}-price`}>{t('blPrice', lang)}</label><input id={`${id}-price`} inputMode="decimal" value={f.price} onChange={(e) => setF({ ...f, price: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-tax`}>{t('blTaxCategory', lang)}</label>
            <select id={`${id}-tax`} value={f.tax} onChange={(e) => setF({ ...f, tax: e.target.value as TaxCategory })}>{TAX_CATEGORIES.map((c) => <option key={c} value={c}>{t(`blTax${c}` as Key, lang)}</option>)}</select></div>
          <div className="field"><label htmlFor={`${id}-sac`}>SAC / HSN</label><input id={`${id}-sac`} inputMode="numeric" value={f.sac} maxLength={8} onChange={(e) => setF({ ...f, sac: e.target.value })} /></div>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('blAddChargeItem', lang)}</button></div>
      </form>
    </section>
  );
}
