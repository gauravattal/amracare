// DEV-057 the in-patient running bill at the desk (handbook 9aq): what the stay has cost so far against the deposit
// held, the deposits taken, a deposit taken here (the patient's account, DEV-042), and the family's link. The family's
// page shows the same figures: both come from the server's one calculation.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import {
  getRunningBill, listFamilyLinks, listLowDeposits, sendFamilyLink, stopFamilyLink,
  type Admission, type FamilyLink, type LowDeposit, type RunningBill,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { AccountPanel } from '../billing/AccountPanel';
import { t, type Lang } from '../i18n';
import { istTime } from './round';
import { Preauth } from './Preauth';
import { StayPackage } from './StayPackage';

const DESK = ['PATIENT_REGISTER', 'BILL_CREATE', 'PAYMENT_COLLECT'];
export const canSeeBill = (p: readonly string[]) => [...DESK, 'BED_MANAGE', 'PACKAGE_ABSORB'].some((x) => p.includes(x));

function linkProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    if (x.code === 'bad-phone') return t('rbErrPhone', lang);
    if (x.code === 'admission-closed') return t('ipErrClosed', lang);
    if (x.code === 'messages-off') return t('rbErrOff', lang);
  }
  return t('errGeneric', lang);
}

export function LowDeposits({ lang, stamp }: { lang: Lang; stamp: number }) {
  const [list, setList] = useState<LowDeposit[]>([]);
  useEffect(() => { listLowDeposits().then((r) => setList(r.data as LowDeposit[])).catch(() => setList([])); }, [stamp]);
  if (list.length === 0) return null;
  return (
    <div className="notice" role="status" aria-label={t('rbLowTitle', lang)}>
      <strong>{t('rbLowTitle', lang)}</strong>
      <ul>{list.map((l) => <li key={l.admissionId}>{fill(t('rbLowRow', lang), { number: l.admissionNumber, name: l.patientName, bed: l.bedCode ?? '', left: l.left })}</li>)}</ul>
    </div>
  );
}

export function RunningBillScreen({ lang, admission, permissions, onClose }: { lang: Lang; admission: Admission; permissions: readonly string[]; onClose: () => void }) {
  const [bill, setBill] = useState<RunningBill | null>(null);
  const [failed, setFailed] = useState(false);
  const [paying, setPaying] = useState(false);
  const [tick, setTick] = useState(0);
  const id = useId();
  const load = useCallback(() => { getRunningBill(admission.id).then((r) => { setBill(r.data as RunningBill); setFailed(false); }).catch(() => setFailed(true)); }, [admission.id]);
  useEffect(load, [load, tick]);
  const desk = DESK.some((x) => permissions.includes(x));
  return (
    <>
      <p><button type="button" className="btn ghost" onClick={onClose}>{t('rbBack', lang)}</button></p>
      <h1>{fill(t('rbTitle', lang), { name: admission.patientName })}</h1>
      {failed && <p role="alert" className="notice">{t('errGeneric', lang)}</p>}
      {bill && (
        <section className="panel stack" aria-labelledby={`${id}-h`}>
          <h2 id={`${id}-h`}>{fill(t('rbSoFar', lang), { number: bill.admissionNumber })}</h2>
          {bill.low && <p className="notice" role="alert">{fill(t('rbLow', lang), { level: bill.lowLevel })}</p>}
          {bill.noDeposit && <p className="notice">{t('rbNoDeposit', lang)}</p>}
          <dl className="figures" aria-label={t('rbFigures', lang)}>
            {bill.stayPackage
              ? <><dt>{fill(t('pkLine', lang), { name: bill.stayPackage.name })}</dt><dd>₹{bill.stayPackage.price}</dd>
                  <dt>{t('pkOutside', lang)}</dt><dd>₹{bill.stayPackage.outside}</dd></>
              : <><dt>{fill(t('rbBedDays', lang), { n: String(bill.bedDays ?? 0) })}</dt><dd>₹{bill.bedCharges}</dd>
                  <dt>{t('rbConsumables', lang)}</dt><dd>₹{bill.consumables}</dd></>}
            <dt><strong>{t('rbTotal', lang)}</strong></dt><dd><strong>₹{bill.total}</strong></dd>
            {bill.cover && <>{/* DEV-071 (EC-46): the payer's part and the patient's */}
              <dt>{fill(t('rbCovered', lang), { payer: bill.cover.payerName })}</dt><dd>₹{bill.cover.covered}</dd>
              <dt>{t('rbApproved', lang)}</dt><dd>₹{bill.cover.approved}{bill.cover.requested ? ` / ${fill(t('rbAsked', lang), { amount: bill.cover.requested })}` : ''}</dd>
              <dt><strong>{t('rbPatientShare', lang)}</strong></dt><dd><strong>₹{bill.cover.patientShare}</strong></dd></>}
            <dt>{t('rbHeld', lang)}</dt><dd>₹{bill.held}</dd>
            {bill.left.startsWith('-')
              ? <><dt><strong>{t('rbToPay', lang)}</strong></dt><dd><strong>₹{bill.toPay}</strong></dd></>
              : <><dt><strong>{t('rbLeft', lang)}</strong></dt><dd><strong>₹{bill.left}</strong></dd></>}
          </dl>
          <p className="muted small">{fill(t('rbAsOf', lang), { time: istTime(bill.asOf) })}</p>
          {bill.cover?.overLimit && <p className="notice" role="alert">{fill(t('rbOverLimit', lang), { amount: bill.cover.approved })}</p>}
          {bill.cover?.nearLimit && <p className="notice" role="status">{fill(t('rbNearLimit', lang), { amount: bill.cover.approved })}</p>}
          <h3 className="plain">{t('rbDeposits', lang)}</h3>
          {bill.deposits.length === 0 ? <p className="muted">{t('rbNoDeposits', lang)}</p> : (
            <ul className="note-versions" aria-label={t('rbDeposits', lang)}>
              {bill.deposits.map((d) => <li key={d.paymentId}>{d.receipt} · {d.method} · ₹{d.amount} · {istTime(d.paidAt)} · {d.takenBy}</li>)}
            </ul>
          )}
          {permissions.includes('PAYMENT_COLLECT') && !paying && <div className="actions"><button type="button" className="btn" onClick={() => setPaying(true)}>{t('rbTakeDeposit', lang)}</button></div>}
        </section>
      )}
      {bill && <StayPackage lang={lang} bill={bill} permissions={permissions} onChange={setBill} />}
      {bill && <Preauth lang={lang} admissionId={admission.id} patientId={admission.patientId} permissions={permissions} onChange={load} />}
      {paying && <AccountPanel lang={lang} patientId={admission.patientId} permissions={permissions} onClose={() => { setPaying(false); setTick((n) => n + 1); }} />}
      {desk && <FamilyLinks lang={lang} admission={admission} />}
    </>
  );
}

function FamilyLinks({ lang, admission }: { lang: Lang; admission: Admission }) {
  const [links, setLinks] = useState<FamilyLink[]>([]);
  const [phone, setPhone] = useState('');
  const [language, setLanguage] = useState<'en' | 'mr' | 'hi'>(lang === 'en' || lang === 'hi' ? lang : 'mr');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  const load = useCallback(() => { listFamilyLinks(admission.id).then((r) => setLinks(r.data as FamilyLink[])).catch(() => setLinks([])); }, [admission.id]);
  useEffect(load, [load]);
  const send = async (e: FormEvent) => {
    e.preventDefault();
    if (!/^(\+91)?[6-9]\d{9}$/.test(phone.replace(/[\s-]/g, ''))) { setMsg({ ok: false, text: t('rbErrPhone', lang) }); return; }
    try {
      const l = (await sendFamilyLink(admission.id, { phone: phone.replace(/[\s-]/g, ''), language })).data as FamilyLink;
      setMsg({ ok: true, text: fill(t('rbSent', lang), { phone: l.phone }) });
      setPhone(''); load();
    } catch (x) { setMsg({ ok: false, text: linkProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('rbFamily', lang)}</h2>
      <p className="muted">{t('rbFamilyLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {links.length > 0 && (
        <ul className="note-versions" aria-label={t('rbLinks', lang)}>
          {links.map((l) => (
            <li key={l.id}>
              <span>{l.phone} · {l.language.toUpperCase()} · {fill(t('rbSentBy', lang), { who: l.createdBy, time: istTime(l.createdAt) })}
                {l.lastSeenAt ? ` · ${fill(t('rbSeen', lang), { time: istTime(l.lastSeenAt) })}` : ''}{l.active ? '' : ` · ${t('rbStopped', lang)}`}</span>
              {l.active && <button type="button" className="btn ghost" onClick={() => void stopFamilyLink(admission.id, l.id).then(() => { setMsg({ ok: true, text: t('rbStoppedMsg', lang) }); load(); })
                .catch((x) => setMsg({ ok: false, text: linkProblem(x, lang) }))}>{fill(t('rbStop', lang), { phone: l.phone })}</button>}
            </li>
          ))}
        </ul>
      )}
      <form className="stack lab-form" noValidate onSubmit={(e) => void send(e)} aria-label={t('rbSendTitle', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-p`}>{t('rbPhone', lang)}</label><input id={`${id}-p`} inputMode="tel" autoComplete="off" value={phone} onChange={(e) => setPhone(e.target.value)} /></div>
          <div className="field"><label htmlFor={`${id}-l`}>{t('rbLanguage', lang)}</label>
            <select id={`${id}-l`} value={language} onChange={(e) => setLanguage(e.target.value as 'en' | 'mr' | 'hi')}>
              <option value="mr">मराठी</option><option value="hi">हिंदी</option><option value="en">English</option></select></div>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('rbSend', lang)}</button></div>
      </form>
    </section>
  );
}
