// DEV-043 (handbook 9aa): the offline counter. On a registered device, reception and billing keep working when the
// internet is down (EC-56): register a patient, correct their details, give a token, make an OPD bill and take cash.
// Every action becomes a command kept encrypted on the device and sent in order when the connection is back, by
// itself every 30 seconds or with "Sync now"; sending again is safe (EC-60). Bills and receipts get the device's own
// numbers (B07/2627/000001), so the printed bill is the one the server records. The bill is saved before it is
// printed; print it again or send a WhatsApp copy if the printer is off (EC-59). UPI and card never work offline.
import { useCallback, useEffect, useId, useRef, useState } from 'react';
import {
  getSyncState, listChargeItems, listSessions, searchPatients, syncCommands,
  type ChargeItem, type PatientSummary, type Session, type SyncState,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { billMessage, changes, line, rupees, toPaise, totals, whatsappLink, type Field } from './offline';
import { OfflineQueue, type Command, type Outcome, type Result } from './queue';
import { OfflineStore } from './store';

interface P { id: string; number?: string; fullName: string; sex: string; phone?: string; locality?: string; preferredLanguage: string }
interface BillLine { chargeItemId: string; description: string; sacCode?: string; qty: number; unitPrice: string; taxRate: string }
interface Saved { bill: string; receipt: string | null; payable: number; cash: number; html: string; patient: P }

const SYNC_MS = 30_000;
const rate = (c: ChargeItem) => (c.taxCategory === 'EXEMPT' ? '0' : c.taxCategory.slice(4));

function useOnline(): boolean {
  const [on, setOn] = useState(() => navigator.onLine);
  useEffect(() => {
    const a = () => setOn(true), b = () => setOn(false);
    window.addEventListener('online', a); window.addEventListener('offline', b);
    return () => { window.removeEventListener('online', a); window.removeEventListener('offline', b); };
  }, []);
  return on;
}

function printHtml(html: string) {
  const href = URL.createObjectURL(new Blob([html], { type: 'text/html' }));
  const w = window.open(href, '_blank');
  if (w) w.addEventListener('load', () => w.print(), { once: true });
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
}

const esc = (s: string) => s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));

export function OfflineCounter({ lang, userName, hospital }: { lang: Lang; userName: string; hospital: string }) {
  const online = useOnline();
  const [q, setQ] = useState<OfflineQueue | null>(null);
  const [waiting, setWaiting] = useState<Command[]>([]);
  const [outcomes, setOutcomes] = useState<Outcome[]>([]);
  const [charges, setCharges] = useState<ChargeItem[]>([]);
  const [sessions, setSessions] = useState<Session[]>([]);
  const [patients, setPatients] = useState<Record<string, P>>({});
  const [chosen, setChosen] = useState<P | null>(null);
  const [note, setNote] = useState<{ ok: boolean; text: string } | null>(null);
  const [saved, setSaved] = useState<Saved | null>(null);
  const busy = useRef(false);

  useEffect(() => {
    let store: OfflineStore | null = null;
    void OfflineStore.open().then((s) => { store = s; setQ(new OfflineQueue(s)); });
    return () => store?.close();
  }, []);

  const reload = useCallback(async (queue: OfflineQueue) => {
    setWaiting(await queue.waiting());
    setOutcomes(await queue.outcomes());
    setCharges((await queue.kept<ChargeItem[]>('charges')) ?? []);
    setSessions((await queue.kept<Session[]>('sessions')) ?? []);
    setPatients((await queue.kept<Record<string, P>>('patients')) ?? {});
  }, []);

  const remember = useCallback(async (queue: OfflineQueue, list: P[]) => {
    const all = { ...((await queue.kept<Record<string, P>>('patients')) ?? {}) };
    for (const p of list) all[p.id] = { ...all[p.id], ...p };
    await queue.keep('patients', all);
    setPatients(all);
  }, []);

  /** Sends what waits; refreshes the kept charges, sessions and the device's numbers. */
  const sync = useCallback(async (queue: OfflineQueue, quiet = false) => {
    if (busy.current) return;
    busy.current = true;
    try {
      // what the counter needs offline is kept first, so a failed sync never leaves it without charges or sessions
      await queue.keep('charges', ((await listChargeItems()).data as ChargeItem[]).filter((c) => c.active));
      const today = new Date(Date.now() + 5.5 * 3600_000).toISOString().slice(0, 10);
      await queue.keep('sessions', (await listSessions({ from: today, days: 1 })).data as Session[]);
      const st = (await getSyncState()).data as SyncState;
      await queue.setSeries(st.seriesCode, st.financialYear.replace(/^20(\d\d)-(\d\d)$/, '$1$2'), st.lastBill ?? 0, st.lastReceipt ?? 0);
      const r = await queue.sync(async (cmds) => (await syncCommands({ commands: cmds as never })).data as { results: Result[]; lastSeq: number });
      const done = r.applied + r.rejected.length;
      // numbers given by the server to patients registered offline
      const regs = (await queue.outcomes()).filter((o) => o.result.status === 'APPLIED' && o.result.patientNumber);
      const all = { ...((await queue.kept<Record<string, P>>('patients')) ?? {}) };
      for (const o of regs) { const id = o.label.split('|')[1]; if (id && all[id] && !all[id].number) all[id] = { ...all[id], number: o.result.patientNumber }; }
      await queue.keep('patients', all);
      if (!quiet || done > 0)
        setNote(r.stopped ? { ok: false, text: fill(t('ofStopped', lang), { why: r.stopped.error ?? r.stopped.errorCode ?? '' }) }
          : { ok: r.rejected.length === 0, text: fill(t(r.rejected.length ? 'ofSyncedWithRejected' : 'ofSynced', lang), { n: String(r.applied), r: String(r.rejected.length) }) });
    } catch {
      if (!quiet) setNote({ ok: false, text: t('ofSyncFailed', lang) });
    } finally {
      busy.current = false;
      await reload(queue);
    }
  }, [lang, reload]);

  useEffect(() => { if (q) void reload(q).then(() => { if (navigator.onLine) void sync(q, true); }); }, [q, reload, sync]);
  useEffect(() => {
    if (!q || !online) return;
    void sync(q, true);
    const h = setInterval(() => void sync(q, true), SYNC_MS);
    return () => clearInterval(h);
  }, [q, online, sync]);

  if (!q) return null;
  const add = async (type: Command['type'], body: unknown, label: string) => {
    await q.add(type, body, userName, label);
    await reload(q);
    if (navigator.onLine) void sync(q, true);
  };

  return (
    <div className="stack">
      <p role="status" className={waiting.length ? 'banner warn' : 'banner'}>
        {waiting.length ? fill(t(online ? 'ofWaitingOnline' : 'ofWaitingOffline', lang), { n: String(waiting.length) }) : t(online ? 'ofAllSynced' : 'ofOfflineNothing', lang)}
        {waiting.length > 0 && online && <> <button type="button" className="btn ghost" onClick={() => void sync(q)}>{t('ofSyncNow', lang)}</button></>}
      </p>
      {note && <p role={note.ok ? 'status' : 'alert'} className={note.ok ? 'notice ok' : 'notice'}>{note.text}</p>}
      <FindOrRegister lang={lang} online={online} patients={patients} onPick={setChosen}
        onFound={(list) => remember(q, list)}
        onRegister={async (p) => {
          await remember(q, [p]);
          await add('PATIENT_REGISTER', { patientId: p.id, fullName: p.fullName, sex: p.sex, ageYears: (p as P & { age?: number }).age, phone: p.phone || undefined,
            locality: p.locality || undefined, preferredLanguage: p.preferredLanguage }, `${fill(t('ofLabelRegister', lang), { name: p.fullName })}|${p.id}`);
          setChosen(p);
          setNote({ ok: true, text: fill(t('ofRegistered', lang), { name: p.fullName }) });
        }} />
      {chosen && <Chosen key={chosen.id} lang={lang} p={chosen} sessions={sessions} charges={charges}
        onEdit={async (after) => {
          const ch = changes(chosen as unknown as Record<Field, string>, after as unknown as Record<Field, string>);
          if (Object.keys(ch).length === 0) return;
          await remember(q, [{ ...chosen, ...after }]);
          await add('PATIENT_UPDATE', { patientId: chosen.id, changes: ch }, fill(t('ofLabelUpdate', lang), { name: after.fullName }));
          setChosen({ ...chosen, ...after });
          setNote({ ok: true, text: t('ofUpdated', lang) });
        }}
        onToken={async (s) => {
          await add('QUEUE_CHECKIN', { sessionKey: s.key, patientId: chosen.id }, fill(t('ofLabelToken', lang), { name: chosen.fullName, doctor: s.doctorName }));
          setNote({ ok: true, text: fill(t('ofTokenQueued', lang), { doctor: s.doctorName }) });
        }}
        onBill={async (lines, cashPaise) => {
          const t2 = totals(lines.map((l) => line(toPaise(l.unitPrice)! * l.qty, Number(l.taxRate))));
          const cash = Math.min(cashPaise, t2.payable);
          const n = await q.takeNumbers(cash > 0);
          const html = billPage(hospital, n.bill, n.receipt, chosen, lines, t2, cash, userName);
          await add('BILL_CASH', { billId: crypto.randomUUID(), patientId: chosen.id, billNumber: n.bill, receiptNumber: n.receipt ?? undefined,
            cash: cash > 0 ? rupees(cash) : undefined, lines: lines.map((l) => ({ ...l, sacCode: l.sacCode || undefined })) },
            fill(t('ofLabelBill', lang), { number: n.bill, name: chosen.fullName }));
          setSaved({ bill: n.bill, receipt: n.receipt, payable: t2.payable, cash, html, patient: chosen });
          printHtml(html);
        }} />}
      {saved && <section className="panel stack" aria-labelledby="of-saved">
        <h2 id="of-saved">{fill(t('ofBillSaved', lang), { number: saved.bill })}</h2>
        <p>{fill(t('ofBillSavedLead', lang), { amount: rupees(saved.payable), cash: rupees(saved.cash), receipt: saved.receipt ?? '—' })}</p>
        <div className="actions">
          <button type="button" className="btn" onClick={() => printHtml(saved.html)}>{t('ofPrintAgain', lang)}</button>
          <a className="btn ghost" target="_blank" rel="noreferrer"
            href={whatsappLink(saved.patient.phone, billMessage(hospital, saved.bill, saved.patient.fullName, saved.payable, saved.cash, saved.receipt))}>{t('ofWhatsApp', lang)}</a>
        </div>
      </section>}
      {waiting.length > 0 && <ul className="results" aria-label={t('ofWaitingList', lang)}>
        {waiting.map((c) => <li key={c.seq}><span>{c.seq}. {c.label.split('|')[0]}</span><span className="muted">{new Date(c.doneAt).toLocaleTimeString()}</span></li>)}
      </ul>}
      {outcomes.some((o) => o.result.status === 'REJECTED') && <ul className="results" aria-label={t('ofRejectedList', lang)}>
        {outcomes.filter((o) => o.result.status === 'REJECTED').map((o) => <li key={o.result.commandId}><span>{o.label.split('|')[0]}</span>
          <span className="flag critical">{o.result.error}</span></li>)}
      </ul>}
    </div>
  );
}

function FindOrRegister({ lang, online, patients, onPick, onFound, onRegister }: {
  lang: Lang; online: boolean; patients: Record<string, P>; onPick: (p: P) => void; onFound: (list: P[]) => Promise<void>; onRegister: (p: P) => Promise<void>;
}) {
  const [find, setFind] = useState('');
  const [name, setName] = useState('');
  const [sex, setSex] = useState('FEMALE');
  const [age, setAge] = useState('');
  const [phone, setPhone] = useState('');
  const [locality, setLocality] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  useEffect(() => {
    if (!online || find.trim().length < 2) return;
    const h = setTimeout(() => {
      void searchPatients({ q: find.trim(), limit: 10 }).then((r) => onFound((r.data as PatientSummary[]).map((s) => ({ id: s.id, number: s.number, fullName: s.fullName,
        sex: s.sex ?? 'UNKNOWN', phone: s.phone, locality: s.locality, preferredLanguage: 'mr' })))).catch(() => undefined);
    }, 300);
    return () => clearTimeout(h);
  }, [find, online, onFound]);
  const needle = find.trim().toLowerCase();
  const found = needle.length < 2 ? [] : Object.values(patients).filter((p) =>
    p.fullName.toLowerCase().includes(needle) || (p.number ?? '').toLowerCase().includes(needle) || (p.phone ?? '').replace(/\D/g, '').includes(needle.replace(/\D/g, '') || '§')).slice(0, 10);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('ofPatient', lang)}</h2>
      <div className="field"><label htmlFor={`${id}-f`}>{t('blFindPatient', lang)}</label><input id={`${id}-f`} type="search" autoComplete="off" value={find} onChange={(e) => setFind(e.target.value)} /></div>
      {found.length > 0 && <ul className="results" aria-label={t('ofFound', lang)}>
        {found.map((p) => <li key={p.id}><span><strong>{p.fullName}</strong> · {p.number ?? t('ofNumberLater', lang)}{p.phone ? ` · ${p.phone}` : ''}</span>
          <button type="button" className="btn" onClick={() => onPick(p)}>{fill(t('ofChoose', lang), { name: p.fullName })}</button></li>)}
      </ul>}
      <fieldset className="stack calc">
        <legend>{t('ofRegisterNew', lang)}</legend>
        <div className="field inline"><label htmlFor={`${id}-n`}>{t('ofName', lang)}</label><input id={`${id}-n`} maxLength={120} value={name} onChange={(e) => setName(e.target.value)} /></div>
        <div className="actions" role="radiogroup" aria-label={t('ofSex', lang)}>
          {(['FEMALE', 'MALE', 'OTHER'] as const).map((s) => <label key={s} className="check"><input type="radio" name={`${id}-s`} checked={sex === s} onChange={() => setSex(s)} /> {t(s === 'FEMALE' ? 'ofFemale' : s === 'MALE' ? 'ofMale' : 'ofOther', lang)}</label>)}
        </div>
        <div className="field inline"><label htmlFor={`${id}-a`}>{t('ofAge', lang)}</label><input id={`${id}-a`} inputMode="numeric" maxLength={3} value={age} onChange={(e) => setAge(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-p`}>{t('ofPhone', lang)}</label><input id={`${id}-p`} inputMode="tel" maxLength={15} value={phone} onChange={(e) => setPhone(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-l`}>{t('ofLocality', lang)}</label><input id={`${id}-l`} maxLength={80} value={locality} onChange={(e) => setLocality(e.target.value)} /></div>
        {problem && <p role="alert" className="notice">{problem}</p>}
        <div className="actions"><button type="button" className="btn primary" onClick={() => {
          const a = Number(age);
          if (!name.trim() || !/^\d{1,3}$/.test(age) || a > 120) { setProblem(t('ofErrRegister', lang)); return; }
          setProblem(null);
          const p = { id: crypto.randomUUID(), fullName: name.trim(), sex, phone: phone.trim(), locality: locality.trim(), preferredLanguage: lang, age: a } as P & { age: number };
          setName(''); setAge(''); setPhone(''); setLocality('');
          void onRegister(p);
        }}>{t('ofRegister', lang)}</button></div>
      </fieldset>
    </section>
  );
}

function Chosen({ lang, p, sessions, charges, onEdit, onToken, onBill }: {
  lang: Lang; p: P; sessions: Session[]; charges: ChargeItem[];
  onEdit: (after: P) => Promise<void>; onToken: (s: Session) => Promise<void>; onBill: (lines: BillLine[], cash: number) => Promise<void>;
}) {
  const [name, setName] = useState(p.fullName);
  const [phone, setPhone] = useState(p.phone ?? '');
  const [locality, setLocality] = useState(p.locality ?? '');
  const [session, setSession] = useState('');
  const [charge, setCharge] = useState('');
  const [qty, setQty] = useState('1');
  const [lines, setLines] = useState<BillLine[]>([]);
  const [cash, setCash] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  const t2 = totals(lines.map((l) => line(toPaise(l.unitPrice)! * l.qty, Number(l.taxRate))));
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{p.fullName} · {p.number ?? t('ofNumberLater', lang)}</h2>
      <fieldset className="stack calc">
        <legend>{t('ofEdit', lang)}</legend>
        <div className="field inline"><label htmlFor={`${id}-n`}>{t('ofName', lang)}</label><input id={`${id}-n`} maxLength={120} value={name} onChange={(e) => setName(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-p`}>{t('ofPhone', lang)}</label><input id={`${id}-p`} inputMode="tel" maxLength={15} value={phone} onChange={(e) => setPhone(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-l`}>{t('ofLocality', lang)}</label><input id={`${id}-l`} maxLength={80} value={locality} onChange={(e) => setLocality(e.target.value)} /></div>
        <div className="actions"><button type="button" className="btn" onClick={() => void onEdit({ ...p, fullName: name.trim() || p.fullName, phone: phone.trim(), locality: locality.trim() })}>
          {t('ofSaveDetails', lang)}</button></div>
      </fieldset>
      <fieldset className="stack calc">
        <legend>{t('ofToken', lang)}</legend>
        {sessions.length === 0 ? <p className="muted">{t('ofNoSessions', lang)}</p> : <>
          <div className="field inline"><label htmlFor={`${id}-s`}>{t('ofDoctor', lang)}</label>
            <select id={`${id}-s`} value={session} onChange={(e) => setSession(e.target.value)}>
              <option value="">{t('choose', lang)}</option>
              {sessions.map((s) => <option key={s.key} value={s.key}>{s.doctorName} · {s.start}–{s.end}</option>)}
            </select></div>
          <div className="actions"><button type="button" className="btn" onClick={() => {
            const s = sessions.find((x) => x.key === session);
            if (s) void onToken(s);
          }}>{t('ofGiveToken', lang)}</button></div>
        </>}
      </fieldset>
      <fieldset className="stack calc">
        <legend>{t('ofBill', lang)}</legend>
        {charges.length === 0 ? <p className="muted">{t('ofNoCharges', lang)}</p> : <>
          <div className="field inline"><label htmlFor={`${id}-c`}>{t('blCharge', lang)}</label>
            <select id={`${id}-c`} value={charge} onChange={(e) => setCharge(e.target.value)}>
              <option value="">{t('choose', lang)}</option>
              {charges.map((c) => <option key={c.id} value={c.id}>{c.name} · ₹{c.price}{rate(c) !== '0' ? ` · GST ${rate(c)}%` : ''}</option>)}
            </select></div>
          <div className="field inline"><label htmlFor={`${id}-q`}>{t('blQty', lang)}</label><input id={`${id}-q`} inputMode="numeric" maxLength={4} value={qty} onChange={(e) => setQty(e.target.value)} /></div>
          <div className="actions"><button type="button" className="btn" onClick={() => {
            const c = charges.find((x) => x.id === charge), n = Number(qty);
            if (!c || !/^\d{1,4}$/.test(qty) || n < 1) return;
            setLines([...lines, { chargeItemId: c.id, description: c.name, sacCode: c.sacCode, qty: n, unitPrice: c.price, taxRate: rate(c) }]);
            setCharge(''); setQty('1');
          }}>{t('ofAddLine', lang)}</button></div>
        </>}
        {lines.length > 0 && <>
          <ul className="results" aria-label={t('ofLines', lang)}>
            {lines.map((l, i) => <li key={i}><span>{l.description} × {l.qty}</span><span>₹{rupees(toPaise(l.unitPrice)! * l.qty)}</span></li>)}
          </ul>
          <p role="status" className="bill-total">{fill(t('ofTotal', lang), { total: rupees(t2.total), ro: rupees(t2.roundOff), payable: rupees(t2.payable) })}</p>
          <div className="field inline"><label htmlFor={`${id}-k`}>{t('ofCash', lang)}</label><input id={`${id}-k`} inputMode="decimal" placeholder={rupees(t2.payable)} value={cash} onChange={(e) => setCash(e.target.value)} /></div>
          <p className="muted small">{t('ofCashOnly', lang)}</p>
          {problem && <p role="alert" className="notice">{problem}</p>}
          <div className="actions"><button type="button" className="btn primary" onClick={() => {
            const c = cash.trim() === '' ? t2.payable : toPaise(cash);
            if (c === null || c > t2.payable) { setProblem(fill(t('pyErrUpTo', lang), { due: rupees(t2.payable) })); return; }
            setProblem(null);
            void onBill(lines, c).then(() => { setLines([]); setCash(''); });
          }}>{t('ofSaveBill', lang)}</button></div>
        </>}
      </fieldset>
    </section>
  );
}

/** The bill and receipt as printed on the counter; the server records the same numbers and amounts. */
function billPage(hospital: string, bill: string, receipt: string | null, p: P, lines: BillLine[], t: ReturnType<typeof totals>, cash: number, by: string): string {
  const rows = lines.map((l) => {
    const amount = toPaise(l.unitPrice)! * l.qty;
    return `<tr><td>${esc(l.description)}</td><td class="r">${l.qty}</td><td class="r">${l.unitPrice}</td><td class="r">${l.taxRate}%</td><td class="r">${rupees(amount)}</td></tr>`;
  }).join('');
  const gst = t.byRate.filter((r) => r.rate > 0).map((r) => `<tr><td>GST ${r.rate}%</td><td class="r">${rupees(r.taxable)}</td><td class="r">${rupees(r.cgst)}</td><td class="r">${rupees(r.sgst)}</td></tr>`).join('');
  return `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>${esc(bill)}</title><style>
@page { size: A5; margin: 8mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 9pt; } table { border-collapse: collapse; width: 100%; }
td, th { border-bottom: 1px solid #aaa; padding: 2px 3px; text-align: left; } .r { text-align: right; } h1 { font-size: 12pt; margin: 0; }
</style></head><body><h1>${esc(hospital)}</h1><p><b>${gst ? 'Tax invoice / Bill of supply' : 'Bill of supply'} ${esc(bill)}</b> · ${new Date().toLocaleDateString('en-IN')}<br>
Patient: ${esc(p.fullName)}${p.number ? ` (${esc(p.number)})` : ''}</p>
<table><thead><tr><th>Item</th><th class="r">Qty</th><th class="r">Rate ₹</th><th class="r">GST</th><th class="r">Amount ₹</th></tr></thead><tbody>${rows}</tbody></table>
${gst ? `<table><thead><tr><th>Rate</th><th class="r">Taxable ₹</th><th class="r">CGST ₹</th><th class="r">SGST ₹</th></tr></thead><tbody>${gst}</tbody></table>` : ''}
<p>Total ₹${rupees(t.total)} · Round off ₹${rupees(t.roundOff)} · <b>Payable ₹${rupees(t.payable)}</b></p>
${cash > 0 && receipt ? `<p><b>Receipt ${esc(receipt)}</b>: received ₹${rupees(cash)} in cash</p>` : ''}<p>${esc(by)} · made on an offline counter</p></body></html>`;
}
