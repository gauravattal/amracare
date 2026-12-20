// DEV-041 payments on a bill (handbook 9x): what is due, take cash (with change to give), card (approval number),
// UPI through the gateway (a QR; the screen checks every few seconds and the gateway's webhook usually answers first),
// or the patient's credit note; print receipts; and give money back (BILL_CANCEL). EC-37 and EC-38: while a UPI
// payment waits nothing else is taken; "Check payment" asks the gateway; stopping asks the gateway first.
import { useCallback, useEffect, useId, useState } from 'react';
import { apiBlob } from '../api/client';
import {
  approveBillCreditNote, cancelUpi, checkUpi, fakePay, payFromBalance, rejectBillCreditNote, requestBillCreditNote, getBillAccount, listPatientCreditNotes, payCard, payCash, payWithCreditNote, refundBill, refundCreditNote, startUpi,
  type Account, type Bill, type CreditNoteBalance, type Payment, type UpiPayment,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { inr } from './billing';
import { amountOk, canCollect, canRefund, changeDue, isZero, paymentProblem, UPI_CHECK_MS } from './payments';

export type Method = 'CASH' | 'CARD' | 'UPI';
export const METHOD: Record<string, Key> = { CASH: 'pyCash', CARD: 'pyCard', UPI: 'pyUpi', CREDIT_NOTE: 'pyCreditNote' };
export const STATUS: Record<string, Key> = { PENDING: 'pyWaiting', PAID: 'pyPaid', FAILED: 'pyStopped' };

/** Opens a printable page from the API (a receipt, a voucher, a credit note) and prints it. */
export async function printPage(path: string) {
  const blob = await apiBlob(path);
  const href = URL.createObjectURL(new Blob([blob], { type: 'text/html' }));
  const w = window.open(href, '_blank');
  if (w) w.addEventListener('load', () => w.print(), { once: true });
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
}

export function PaymentsPanel({ lang, bill, permissions }: { lang: Lang; bill: Bill; permissions: readonly string[] }) {
  const canTake = permissions.includes('PAYMENT_COLLECT');
  const canGiveBack = permissions.includes('BILL_CANCEL');
  const [acc, setAcc] = useState<Account | null>(null);
  const [notes, setNotes] = useState<CreditNoteBalance[]>([]);
  const [qr, setQr] = useState<UpiPayment | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const id = useId();

  const load = useCallback(async () => {
    const a = (await getBillAccount(bill.id)).data as Account;
    setAcc(a);
    if (canTake || canGiveBack) setNotes((await listPatientCreditNotes(bill.patientId)).data as CreditNoteBalance[]);
    return a;
  }, [bill.id, bill.patientId, canTake, canGiveBack]);
  useEffect(() => { void load().catch((x) => setError(paymentProblem(x, lang))); }, [load, lang, bill.status]);

  const act = async (f: () => Promise<{ data: unknown }>, message?: (r: unknown) => string) => {
    setError(null); setDone(null);
    try { const r = (await f()).data; if (message) setDone(message(r)); await load(); }
    catch (x) { setError(paymentProblem(x, lang)); await load().catch(() => undefined); }
  };

  // EC-38: while a UPI payment waits, ask the gateway every few seconds (the webhook usually gets there first)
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

  if (!acc) return null;
  return (
    <section className="stack" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`}>{t('pyTitle', lang)}</h3>
      <p role="status" className="bill-total">{fill(t('pySummary', lang), { payable: acc.payable, paid: acc.paid, due: acc.due })}
        {acc.credited && !isZero(acc.credited) && <> · {fill(t('pyCredited', lang), { credited: acc.credited, net: acc.net ?? '' })}</>}
        {!isZero(acc.toRefund) && <> · <strong className="flag critical">{fill(t('pyToRefund', lang), { amount: acc.toRefund })}</strong></>}</p>
      {pending && <Waiting lang={lang} payment={pending} qr={qr?.payment.id === pending.id ? qr : null} act={act} canTake={canTake} />}
      {canTake && canCollect(acc) && <Collect lang={lang} acc={acc} act={act} onUpi={setQr} />}
      {canTake && canCollect(acc) && !isZero(acc.toRefund) && (
        <div className="actions"><button type="button" className="btn" onClick={() => void act(() => payFromBalance(bill.id, {}),
          (r) => fill(t('pyBalanceUsed', lang), { due: (r as Account).due }))}>{fill(t('pyUseBalance', lang), { amount: inr(acc.toRefund) })}</button></div>
      )}
      {canTake && canCollect(acc) && notes.length > 0 && (
        <ul className="results" aria-label={t('pyCreditNotes', lang)}>
          {notes.map((n) => <li key={n.id}><span>{fill(t('pyNoteLine', lang), { number: n.number, remaining: n.remaining })}</span>
            <button type="button" className="btn" onClick={() => void act(() => payWithCreditNote(bill.id, { creditNoteId: n.id }),
              (r) => fill(t('pyReceived', lang), { amount: (r as Payment).amount, number: (r as Payment).number ?? '' }))}>{fill(t('pyUseNote', lang), { number: n.number })}</button></li>)}
        </ul>
      )}
      {canGiveBack && canRefund(acc) && <GiveBack lang={lang} most={acc.toRefund} label={t('pyRefundBill', lang)}
        onGive={(amount, reason) => act(() => refundBill(bill.id, { amount, reason }), (r) => fill(t('pyRefunded', lang), { amount, number: (r as { number: string }).number }))} />}
      {canGiveBack && !canCollect(acc) && notes.map((n) => <GiveBack key={n.id} lang={lang} most={n.remaining} label={fill(t('pyRefundNote', lang), { number: n.number })}
        onGive={(amount, reason) => act(() => refundCreditNote(n.id, { amount, reason }), (r) => fill(t('pyRefunded', lang), { amount, number: (r as { number: string }).number }))} />)}
      {done && <p role="status" className="notice ok">{done}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      <BillCredits lang={lang} acc={acc} permissions={permissions} act={act} />
      {(acc.payments.length > 0 || acc.refunds.length > 0) && (
        <table className="count-table bill-table">
          <caption>{t('pyHistory', lang)}</caption>
          <thead><tr><th scope="col">{t('pyNumber', lang)}</th><th scope="col">{t('pyHow', lang)}</th><th scope="col">{t('blAmount', lang)}</th><th scope="col">{t('pyState', lang)}</th>
            <th scope="col"><span className="sr-only">{t('pyPrint', lang)}</span></th></tr></thead>
          <tbody>
            {acc.payments.map((p) => (
              <tr key={p.id}><th scope="row">{p.number ?? '—'}</th>
                <td>{t(METHOD[p.method], lang)}{p.cardReference ? ` · ${p.cardReference}` : ''}{p.creditNoteNumber ? ` · ${p.creditNoteNumber}` : ''}</td>
                <td>{p.amount}</td><td>{t(STATUS[p.status], lang)}{p.failureReason ? ` · ${p.failureReason}` : ''}</td>
                <td>{p.status === 'PAID' && <button type="button" className="btn ghost" aria-label={`${t('pyPrint', lang)} ${p.number ?? ''}`}
                  onClick={() => void printPage(`/api/payments/${p.id}/receipt`).catch((x) => setError(paymentProblem(x, lang)))}>{t('pyPrint', lang)}</button>}</td></tr>
            ))}
            {acc.refunds.map((r) => <tr key={r.id}><th scope="row">{r.number}</th><td>{t('pyRefund', lang)} · {r.reason}</td><td>−{r.amount}</td><td>{t('pyPaid', lang)}</td>
              <td><button type="button" className="btn ghost" aria-label={`${t('pyVoucher', lang)} ${r.number}`}
                onClick={() => void printPage(`/api/refunds/${r.id}/voucher`).catch((x) => setError(paymentProblem(x, lang)))}>{t('pyVoucher', lang)}</button></td></tr>)}
          </tbody>
        </table>
      )}
    </section>
  );
}

const CN_STATUS: Record<string, Key> = { REQUESTED: 'acWaitingApproval', APPROVED: 'acApproved', REJECTED: 'acRejected', PAID: 'acTransferred' };

/** EC-40: a discount after posting is a credit note someone else approves; the bill itself never changes. */
function BillCredits({ lang, acc, permissions, act }: { lang: Lang; acc: Account; permissions: readonly string[]; act: Act }) {
  const canAsk = acc.billStatus === 'FINAL' && ['BILL_CREATE', 'BILL_DISCOUNT'].some((p) => permissions.includes(p));
  const [amount, setAmount] = useState('');
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  const notes = acc.creditNotes ?? [];
  if (!canAsk && notes.length === 0) return null;
  return (
    <div className="stack">
      {notes.length > 0 && <ul className="results" aria-label={t('acBillCredits', lang)}>
        {notes.map((n) => <li key={n.id} className="stack">
          <span>{fill(t(n.kind === 'CANCEL' ? 'acCancelNote' : 'acDiscountNote', lang), { number: n.number ?? '—', amount: n.amount })} · {t(CN_STATUS[n.status], lang)} · {n.reason}
            {n.decidedName ? ` · ${n.decidedName}` : ''}</span>
          <div className="actions">
            {n.canDecide && <button type="button" className="btn primary" onClick={() => void act(() => approveBillCreditNote(n.id, {}), () => t('acApprovedNow', lang))}>
              {fill(t('acApproveCredit', lang), { amount: n.amount })}</button>}
            {n.canDecide && <button type="button" className="btn ghost" onClick={() => void act(() => rejectBillCreditNote(n.id, {}), () => t('acRejectedNow', lang))}>
              {t('acReject', lang)}</button>}
            {n.status === 'APPROVED' && <button type="button" className="btn ghost" aria-label={`${t('acPrintCredit', lang)} ${n.number ?? ''}`}
              onClick={() => void printPage(`/api/bill-credit-notes/${n.id}/print`)}>{t('acPrintCredit', lang)}</button>}
          </div></li>)}
      </ul>}
      {canAsk && <fieldset className="stack calc">
        <legend>{t('acAskCredit', lang)}</legend>
        <div className="field inline"><label htmlFor={`${id}-a`}>{t('pyAmount', lang)}</label><input id={`${id}-a`} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-r`}>{t('pyRefundReason', lang)}</label><input id={`${id}-r`} maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} /></div>
        {problem && <p role="alert" className="notice">{problem}</p>}
        <div className="actions"><button type="button" className="btn" onClick={() => {
          if (!amountOk(amount, acc.net ?? acc.payable)) { setProblem(fill(t('pyErrUpTo', lang), { due: acc.net ?? acc.payable })); return; }
          if (!reason.trim()) { setProblem(t('errReasonNeeded', lang)); return; }
          setProblem(null);
          void act(() => requestBillCreditNote(acc.billId, { amount: amount.trim(), reason: reason.trim() }), () => { setAmount(''); setReason(''); return t('acAsked', lang); });
        }}>{t('acAskCreditButton', lang)}</button></div>
      </fieldset>}
    </div>
  );
}

export type Act = (f: () => Promise<{ data: unknown }>, message?: (r: unknown) => string) => Promise<void>;

function Collect({ lang, acc, act, onUpi }: { lang: Lang; acc: Account; act: Act; onUpi: (u: UpiPayment) => void }) {
  const [method, setMethod] = useState<Method>('CASH');
  const [amount, setAmount] = useState(acc.due);
  const [received, setReceived] = useState('');
  const [ref, setRef] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  useEffect(() => { setAmount(acc.due); setReceived(''); setRef(''); }, [acc.due]);
  const change = method === 'CASH' && received.trim() ? changeDue(amount, received) : null;
  const take = () => {
    setProblem(null);
    if (!amountOk(amount, acc.due)) { setProblem(fill(t('pyErrUpTo', lang), { due: acc.due })); return; }
    if (method === 'CASH' && received.trim() && change === null) { setProblem(t('pyErrNotEnough', lang)); return; }
    if (method === 'CARD' && !ref.trim()) { setProblem(t('pyErrCardRef', lang)); return; }
    const a = amount.trim();
    if (method === 'UPI') void act(async () => { const r = await startUpi(acc.billId, { amount: a }); onUpi(r.data as UpiPayment); return r; });
    else void act(() => (method === 'CASH' ? payCash(acc.billId, { amount: a }) : payCard(acc.billId, { amount: a, cardReference: ref.trim() })),
      (r) => fill(t('pyReceived', lang), { amount: (r as Payment).amount, number: (r as Payment).number ?? '' }));
  };
  return (
    <fieldset className="stack calc">
      <legend>{fill(t('pyTake', lang), { due: inr(acc.due) })}</legend>
      <div className="actions" role="radiogroup" aria-label={t('pyHow', lang)}>
        {(['CASH', 'CARD', 'UPI'] as const).map((m) => (
          <label key={m} className="check"><input type="radio" name={`${id}-m`} checked={method === m} onChange={() => setMethod(m)} /> {t(METHOD[m], lang)}</label>
        ))}
      </div>
      <div className="field inline"><label htmlFor={`${id}-a`}>{t('pyAmount', lang)}</label><input id={`${id}-a`} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
      {method === 'CASH' && <div className="field inline"><label htmlFor={`${id}-r`}>{t('pyHanded', lang)}</label>
        <input id={`${id}-r`} inputMode="decimal" value={received} onChange={(e) => setReceived(e.target.value)} />
        {change !== null && <span role="status"> {fill(t('pyChange', lang), { change: inr(change) })}</span>}</div>}
      {method === 'CARD' && <div className="field inline"><label htmlFor={`${id}-c`}>{t('pyCardRef', lang)}</label>
        <input id={`${id}-c`} maxLength={40} autoComplete="off" value={ref} onChange={(e) => setRef(e.target.value)} /></div>}
      {problem && <p role="alert" className="notice">{problem}</p>}
      <div className="actions"><button type="button" className="btn primary" onClick={take}>{method === 'UPI' ? t('pyShowQr', lang) : t('pyTakeNow', lang)}</button></div>
    </fieldset>
  );
}

export function Waiting({ lang, payment, qr, act, canTake }: { lang: Lang; payment: Payment; qr: UpiPayment | null; act: Act; canTake: boolean }) {
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  return (
    <div className="panel stack upi-wait" aria-live="polite">
      <p><strong>{fill(t('pyWaitingFor', lang), { amount: inr(payment.amount) })}</strong></p>
      {qr?.qrImage && <img className="upi-qr" src={qr.qrImage} alt={fill(t('pyQrAlt', lang), { amount: payment.amount })} width={220} height={220} />}
      {qr?.upiLink && <p className="muted"><a href={qr.upiLink}>{t('pyOpenUpi', lang)}</a></p>}
      <p className="muted">{t('pyWaitHelp', lang)}</p>
      {canTake && <div className="actions">
        <button type="button" className="btn primary" onClick={() => void act(() => checkUpi(payment.id),
          (r) => (r as Payment).status === 'PAID' ? fill(t('pyReceived', lang), { amount: (r as Payment).amount, number: (r as Payment).number ?? '' }) : t('pyStillWaiting', lang))}>{t('pyCheck', lang)}</button>
        {payment.gateway === 'fake' && <button type="button" className="btn ghost" onClick={() => void act(() => fakePay(payment.id))}>{t('pyFakePay', lang)}</button>}
      </div>}
      {canTake && <div className="actions">
        <div className="field inline"><label htmlFor={`${id}-r`}>{t('pyStopReason', lang)}</label><input id={`${id}-r`} maxLength={150} value={reason} onChange={(e) => setReason(e.target.value)} /></div>
        <button type="button" className="btn ghost" onClick={() => {
          if (!reason.trim()) { setProblem(t('errReasonNeeded', lang)); return; }
          setProblem(null);
          void act(() => cancelUpi(payment.id, { reason: reason.trim() }), (r) => (r as Payment).status === 'PAID'
            ? fill(t('pyPaidAfterAll', lang), { number: (r as Payment).number ?? '' }) : t('pyStoppedNow', lang));
        }}>{t('pyStop', lang)}</button>
      </div>}
      {problem && <p role="alert" className="notice">{problem}</p>}
    </div>
  );
}

export function GiveBack({ lang, most, label, onGive }: { lang: Lang; most: string; label: string; onGive: (amount: string, reason: string) => Promise<void> }) {
  const [amount, setAmount] = useState(most);
  const [reason, setReason] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const id = useId();
  useEffect(() => setAmount(most), [most]);
  return (
    <fieldset className="stack calc">
      <legend>{label}</legend>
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
