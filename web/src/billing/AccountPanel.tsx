// DEV-042 (handbook 9y): a patient's account at the branch. EC-39: take an advance (cash, card or UPI), see the
// balance and open bills, settle them from the balance. EC-42: give the balance back in cash up to the branch's limit
// (a voucher to sign), or ask for a bank transfer that someone else approves. Approvals waiting at the branch (credit
// notes on bills, bank-transfer refunds) are listed for those who may decide them.
import { useCallback, useEffect, useId, useState } from 'react';
import {
  advanceCard, advanceCash, advanceUpi, approveBillCreditNote, approveRefundRequest, checkUpi, getBillingSettings, getPatientAccount,
  listRefundRequests, listWaitingBillCreditNotes, markRefundTransferred, refundPatientCash, rejectBillCreditNote, rejectRefundRequest, requestBankRefund,
  saveBillingSettings, settlePatientBills,
  type BillCreditNote, type PatientAccount, type Payment, type RefundRequest, type Settled, type UpiPayment,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { inr } from './billing';
import { amountOk, isZero, paymentProblem, UPI_CHECK_MS } from './payments';
import { METHOD, type Method, printPage, STATUS, Waiting } from './PaymentsPanel';
import { paise } from '../pharmacy/purchases';

const IFSC = /^[A-Z]{4}0[A-Z0-9]{6}$/;
const ACCOUNT = /^[0-9]{9,18}$/;

export function AccountPanel({ lang, patientId, permissions, onClose }: { lang: Lang; patientId: string; permissions: readonly string[]; onClose: () => void }) {
  const canTake = permissions.includes('PAYMENT_COLLECT');
  const canGiveBack = permissions.includes('BILL_CANCEL');
  const [acc, setAcc] = useState<PatientAccount | null>(null);
  const [qr, setQr] = useState<UpiPayment | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const id = useId();

  const load = useCallback(async () => setAcc((await getPatientAccount(patientId)).data as PatientAccount), [patientId]);
  useEffect(() => { void load().catch((x) => setError(paymentProblem(x, lang))); }, [load, lang]);

  const act = async (f: () => Promise<{ data: unknown }>, message?: (r: unknown) => string) => {
    setError(null); setDone(null);
    try { const r = (await f()).data; if (message) setDone(message(r)); await load(); }
    catch (x) { setError(paymentProblem(x, lang)); await load().catch(() => undefined); }
  };

  const pending = acc?.pendingUpi;
  useEffect(() => {
    if (!pending) return;
    const h = setInterval(() => {
      void checkUpi(pending.id).then((r) => {
        const p = r.data as Payment;
        if (p.status !== 'PENDING') { setQr(null); if (p.status === 'PAID') setDone(fill(t('pyReceived', lang), { amount: p.amount, number: p.number ?? '' })); void load(); }
      }).catch(() => undefined);
    }, UPI_CHECK_MS);
    return () => clearInterval(h);
  }, [pending, lang, load]);

  if (!acc) return error ? <p role="alert" className="notice">{error}</p> : null;
  const cashMost = (paise(acc.balance) ?? 0n) < (paise(acc.cashRefundLimit) ?? 0n) ? acc.balance : acc.cashRefundLimit;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{fill(t('acTitle', lang), { name: acc.patientName })}</h2>
      <p role="status" className="bill-total">{fill(t('acSummary', lang), { balance: acc.balance, due: acc.due })}</p>
      {acc.openBills.length > 0 && <ul className="results" aria-label={t('acOpenBills', lang)}>
        {acc.openBills.map((b) => <li key={b.billId}><span>{fill(t('acOpenBill', lang), { number: b.number, net: b.net, paid: b.paid, due: b.due })}</span></li>)}
      </ul>}
      {canTake && !isZero(acc.balance) && !isZero(acc.due) && <div className="actions">
        <button type="button" className="btn primary" onClick={() => void act(() => settlePatientBills(patientId),
          (r) => fill(t('acSettled', lang), { amount: (r as Settled).used }))}>{t('acSettle', lang)}</button></div>}
      {pending && <Waiting lang={lang} payment={pending} qr={qr?.payment.id === pending.id ? qr : null} act={act} canTake={canTake} />}
      {canTake && !pending && <Advance lang={lang} patientId={patientId} act={act} onUpi={setQr} />}
      {canGiveBack && !isZero(acc.balance) && !pending && <>
        <CashBack lang={lang} most={cashMost} limit={acc.cashRefundLimit} onGive={(amount, reason) => act(() => refundPatientCash(patientId, { amount, reason }),
          (r) => fill(t('pyRefunded', lang), { amount, number: (r as { number: string }).number }))} />
        <BankBack lang={lang} most={acc.balance} onAsk={(body) => act(() => requestBankRefund(patientId, body), () => t('acTransferAsked', lang))} />
      </>}
      {done && <p role="status" className="notice ok">{done}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {acc.refundRequests.length > 0 && <RequestList lang={lang} requests={acc.refundRequests} act={act} />}
      {(acc.payments.length > 0 || acc.refunds.length > 0) && (
        <table className="count-table bill-table">
          <caption>{t('pyHistory', lang)}</caption>
          <thead><tr><th scope="col">{t('pyNumber', lang)}</th><th scope="col">{t('pyHow', lang)}</th><th scope="col">{t('blAmount', lang)}</th>
            <th scope="col">{t('acUnused', lang)}</th><th scope="col"><span className="sr-only">{t('pyPrint', lang)}</span></th></tr></thead>
          <tbody>
            {acc.payments.map((p) => (
              <tr key={p.id}><th scope="row">{p.number ?? '—'}</th>
                <td>{t(METHOD[p.method], lang)} · {p.billNumber ?? t('acAdvance', lang)}{p.status !== 'PAID' ? ` · ${t(STATUS[p.status], lang)}` : ''}</td>
                <td>{p.amount}</td><td>{p.unallocated ?? '—'}</td>
                <td>{p.status === 'PAID' && <button type="button" className="btn ghost" aria-label={`${t('pyPrint', lang)} ${p.number ?? ''}`}
                  onClick={() => void printPage(`/api/payments/${p.id}/receipt`).catch((x) => setError(paymentProblem(x, lang)))}>{t('pyPrint', lang)}</button>}</td></tr>
            ))}
            {acc.refunds.map((r) => <tr key={r.id}><th scope="row">{r.number}</th>
              <td>{t(r.method === 'BANK_TRANSFER' ? 'acByTransfer' : 'acInCash', lang)} · {r.reason}{r.bankReference ? ` · ${r.bankReference}` : ''}</td><td>−{r.amount}</td><td />
              <td><button type="button" className="btn ghost" aria-label={`${t('pyVoucher', lang)} ${r.number}`}
                onClick={() => void printPage(`/api/refunds/${r.id}/voucher`).catch((x) => setError(paymentProblem(x, lang)))}>{t('pyVoucher', lang)}</button></td></tr>)}
          </tbody>
        </table>
      )}
      <div className="actions"><button type="button" className="btn ghost" onClick={onClose}>{t('blBack', lang)}</button></div>
    </section>
  );
}

type Act = (f: () => Promise<{ data: unknown }>, message?: (r: unknown) => string) => Promise<void>;

function Advance({ lang, patientId, act, onUpi }: { lang: Lang; patientId: string; act: Act; onUpi: (u: UpiPayment) => void }) {
  const [method, setMethod] = useState<Method>('CASH');
  const [amount, setAmount] = useState('');
  const [ref, setRef] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  const take = () => {
    setProblem(null);
    if (!amountOk(amount, '99999999')) { setProblem(t('pyErrAmount', lang)); return; }
    if (method === 'CARD' && !ref.trim()) { setProblem(t('pyErrCardRef', lang)); return; }
    const a = amount.trim();
    const done = (r: unknown) => { setAmount(''); setRef(''); return fill(t('pyReceived', lang), { amount: (r as Payment).amount, number: (r as Payment).number ?? '' }); };
    if (method === 'UPI') void act(async () => { const r = await advanceUpi(patientId, { amount: a }); onUpi(r.data as UpiPayment); setAmount(''); return r; });
    else void act(() => (method === 'CASH' ? advanceCash(patientId, { amount: a }) : advanceCard(patientId, { amount: a, cardReference: ref.trim() })), done);
  };
  return (
    <fieldset className="stack calc">
      <legend>{t('acTakeAdvance', lang)}</legend>
      <div className="actions" role="radiogroup" aria-label={t('pyHow', lang)}>
        {(['CASH', 'CARD', 'UPI'] as const).map((m) => (
          <label key={m} className="check"><input type="radio" name={`${id}-m`} checked={method === m} onChange={() => setMethod(m)} /> {t(METHOD[m], lang)}</label>
        ))}
      </div>
      <div className="field inline"><label htmlFor={`${id}-a`}>{t('pyAmount', lang)}</label><input id={`${id}-a`} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
      {method === 'CARD' && <div className="field inline"><label htmlFor={`${id}-c`}>{t('pyCardRef', lang)}</label>
        <input id={`${id}-c`} maxLength={40} autoComplete="off" value={ref} onChange={(e) => setRef(e.target.value)} /></div>}
      {problem && <p role="alert" className="notice">{problem}</p>}
      <div className="actions"><button type="button" className="btn primary" onClick={take}>{method === 'UPI' ? t('pyShowQr', lang) : t('acTakeAdvanceButton', lang)}</button></div>
    </fieldset>
  );
}

function CashBack({ lang, most, limit, onGive }: { lang: Lang; most: string; limit: string; onGive: (amount: string, reason: string) => Promise<void> }) {
  const [amount, setAmount] = useState(most);
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  useEffect(() => setAmount(most), [most]);
  return (
    <fieldset className="stack calc">
      <legend>{fill(t('acCashBack', lang), { limit: inr(limit) })}</legend>
      <div className="field inline"><label htmlFor={`${id}-a`}>{t('pyAmount', lang)}</label><input id={`${id}-a`} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
      <div className="field inline"><label htmlFor={`${id}-r`}>{t('pyRefundReason', lang)}</label><input id={`${id}-r`} maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} /></div>
      {problem && <p role="alert" className="notice">{problem}</p>}
      <div className="actions"><button type="button" className="btn" onClick={() => {
        if (!amountOk(amount, most)) { setProblem(fill(t('pyErrUpTo', lang), { due: most })); return; }
        if (!reason.trim()) { setProblem(t('errReasonNeeded', lang)); return; }
        setProblem(null);
        void onGive(amount.trim(), reason.trim());
      }}>{fill(t('pyGiveBack', lang), { amount: inr(amount.trim() || '0') })}</button></div>
    </fieldset>
  );
}

function BankBack({ lang, most, onAsk }: { lang: Lang; most: string;
  onAsk: (b: { amount: string; reason: string; accountName: string; accountNumber: string; ifsc: string }) => Promise<void> }) {
  const [amount, setAmount] = useState(most);
  const [reason, setReason] = useState('');
  const [name, setName] = useState('');
  const [number, setNumber] = useState('');
  const [ifsc, setIfsc] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  useEffect(() => setAmount(most), [most]);
  return (
    <fieldset className="stack calc">
      <legend>{t('acBankBack', lang)}</legend>
      <div className="field inline"><label htmlFor={`${id}-a`}>{t('pyAmount', lang)}</label><input id={`${id}-a`} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
      <div className="field inline"><label htmlFor={`${id}-n`}>{t('acAccountName', lang)}</label><input id={`${id}-n`} maxLength={100} autoComplete="off" value={name} onChange={(e) => setName(e.target.value)} /></div>
      <div className="field inline"><label htmlFor={`${id}-c`}>{t('acAccountNumber', lang)}</label><input id={`${id}-c`} inputMode="numeric" maxLength={18} autoComplete="off" value={number} onChange={(e) => setNumber(e.target.value.trim())} /></div>
      <div className="field inline"><label htmlFor={`${id}-i`}>{t('acIfsc', lang)}</label><input id={`${id}-i`} maxLength={11} autoComplete="off" value={ifsc} onChange={(e) => setIfsc(e.target.value.trim().toUpperCase())} /></div>
      <div className="field inline"><label htmlFor={`${id}-r`}>{t('pyRefundReason', lang)}</label><input id={`${id}-r`} maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} /></div>
      {problem && <p role="alert" className="notice">{problem}</p>}
      <div className="actions"><button type="button" className="btn" onClick={() => {
        if (!amountOk(amount, most)) { setProblem(fill(t('pyErrUpTo', lang), { due: most })); return; }
        if (!name.trim() || !ACCOUNT.test(number) || !IFSC.test(ifsc)) { setProblem(t('acErrBank', lang)); return; }
        if (!reason.trim()) { setProblem(t('errReasonNeeded', lang)); return; }
        setProblem(null);
        void onAsk({ amount: amount.trim(), reason: reason.trim(), accountName: name.trim(), accountNumber: number, ifsc });
      }}>{t('acAskTransfer', lang)}</button></div>
    </fieldset>
  );
}

const REQ_STATUS = { REQUESTED: 'acWaitingApproval', APPROVED: 'acApproved', REJECTED: 'acRejected', PAID: 'acTransferred' } as const;

function RequestList({ lang, requests, act }: { lang: Lang; requests: RefundRequest[]; act: Act }) {
  return (
    <ul className="results" aria-label={t('acTransfers', lang)}>
      {requests.map((r) => <RequestRow key={r.id} lang={lang} r={r} act={act} />)}
    </ul>
  );
}

function RequestRow({ lang, r, act }: { lang: Lang; r: RefundRequest; act: Act }) {
  const [ref, setRef] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  return (
    <li className="stack">
      <span>{fill(t('acTransferLine', lang), { amount: r.amount, name: r.accountName, account: r.accountNumber, ifsc: r.ifsc })}
        {r.patientName ? ` · ${r.patientName}` : ''} · {t(REQ_STATUS[r.status], lang)} · {r.requestedName}{r.refundNumber ? ` · ${r.refundNumber}` : ''}</span>
      <div className="actions">
        {r.canDecide && <button type="button" className="btn primary" onClick={() => void act(() => approveRefundRequest(r.id, {}), () => t('acApprovedNow', lang))}>
          {fill(t('acApproveTransfer', lang), { amount: r.amount })}</button>}
        {r.canDecide && <button type="button" className="btn ghost" onClick={() => void act(() => rejectRefundRequest(r.id, {}), () => t('acRejectedNow', lang))}>{t('acReject', lang)}</button>}
      </div>
      {r.status === 'APPROVED' && <div className="actions">
        <div className="field inline"><label htmlFor={`${id}-u`}>{t('acBankRef', lang)}</label><input id={`${id}-u`} maxLength={40} autoComplete="off" value={ref} onChange={(e) => setRef(e.target.value.trim())} /></div>
        <button type="button" className="btn" onClick={() => {
          if (!/^[A-Za-z0-9/-]{4,40}$/.test(ref)) { setProblem(t('acErrBankRef', lang)); return; }
          setProblem(null);
          void act(() => markRefundTransferred(r.id, { bankReference: ref }), () => t('acTransferDone', lang));
        }}>{t('acMarkTransferred', lang)}</button>
      </div>}
      {problem && <p role="alert" className="notice">{problem}</p>}
    </li>
  );
}

/** Things waiting for someone else's approval at the branch: credit notes on bills and bank-transfer refunds. */
export function Approvals({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canCredit = permissions.includes('BILL_DISCOUNT');
  const canRefund = permissions.includes('BILL_CANCEL');
  const [credits, setCredits] = useState<BillCreditNote[]>([]);
  const [requests, setRequests] = useState<RefundRequest[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(async () => {
    if (canCredit) setCredits((await listWaitingBillCreditNotes()).data as BillCreditNote[]);
    if (canRefund) setRequests((await listRefundRequests()).data as RefundRequest[]);
  }, [canCredit, canRefund]);
  useEffect(() => { void load().catch(() => undefined); }, [load]);
  const act = async (f: () => Promise<{ data: unknown }>, message?: (r: unknown) => string) => {
    setError(null); setDone(null);
    try { const r = (await f()).data; if (message) setDone(message(r)); await load(); } catch (x) { setError(paymentProblem(x, lang)); }
  };
  if (credits.length === 0 && requests.length === 0) return done ? <p role="status" className="notice ok">{done}</p> : null;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('acApprovals', lang)}</h2>
      {credits.length > 0 && <ul className="results" aria-label={t('acBillCredits', lang)}>
        {credits.map((n) => <li key={n.id}><span>{fill(t('acCreditLine', lang), { bill: n.billNumber, amount: n.amount, reason: n.reason, by: n.requestedName })}</span>
          <span className="actions">
            {n.canDecide ? <>
              <button type="button" className="btn primary" onClick={() => void act(() => approveBillCreditNote(n.id, {}), () => t('acApprovedNow', lang))}>
                {fill(t('acApproveCredit', lang), { amount: n.amount })}</button>
              <button type="button" className="btn ghost" onClick={() => void act(() => rejectBillCreditNote(n.id, {}), () => t('acRejectedNow', lang))}>{t('acReject', lang)}</button>
            </> : <span className="muted">{t('acSomeoneElse', lang)}</span>}
          </span></li>)}
      </ul>}
      {requests.length > 0 && <RequestList lang={lang} requests={requests} act={act} />}
      {done && <p role="status" className="notice ok">{done}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
    </section>
  );
}

/** The branch's cash refund limit (SETTINGS_MANAGE). */
export function BillingSettingsForm({ lang }: { lang: Lang }) {
  const [limit, setLimit] = useState('');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  useEffect(() => { void getBillingSettings().then((r) => setLimit((r.data as { cashRefundLimit: string }).cashRefundLimit)).catch(() => undefined); }, []);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('acSettings', lang)}</h2>
      <div className="field inline"><label htmlFor={`${id}-l`}>{t('acCashLimit', lang)}</label><input id={`${id}-l`} inputMode="decimal" value={limit} onChange={(e) => setLimit(e.target.value)} /></div>
      <p className="muted">{t('acCashLimitHelp', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'notice ok' : 'notice'}>{msg.text}</p>}
      <div className="actions"><button type="button" className="btn" onClick={() => {
        if (paise(limit) === null) { setMsg({ ok: false, text: t('pyErrAmount', lang) }); return; }
        void saveBillingSettings({ cashRefundLimit: limit.trim() }).then(() => setMsg({ ok: true, text: t('acSaved', lang) })).catch((x) => setMsg({ ok: false, text: paymentProblem(x, lang) }));
      }}>{t('acSave', lang)}</button></div>
    </section>
  );
}
