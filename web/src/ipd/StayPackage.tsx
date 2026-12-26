// DEV-058 the stay's package on the running bill (handbook 9ar, EC-41): what it covers, what lies outside it (the
// patient's to pay) and, for the owner, absorbing a line outside it. The desk puts a package on or takes it off.
import { useEffect, useId, useState } from 'react';
import { ApiProblem } from '../api/client';
import { absorbIpdCharge, applyIpdPackage, listIpdPackages, removeIpdPackage, type IpdPackage, type RunningBill } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';

function packageProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    if (x.code === 'not-outside') return t('pkErrInside', lang);
    if (x.code === 'already-absorbed') return t('pkErrAbsorbed', lang);
    if (x.code === 'admission-closed') return t('ipErrClosed', lang);
    if (x.code === 'package-inactive') return t('pkErrInactive', lang);
  }
  return t('errGeneric', lang);
}

export function StayPackage({ lang, bill, permissions, onChange }: { lang: Lang; bill: RunningBill; permissions: readonly string[]; onChange: (b: RunningBill) => void }) {
  const canSet = permissions.includes('PATIENT_REGISTER') || permissions.includes('BILL_CREATE');
  const canAbsorb = permissions.includes('PACKAGE_ABSORB');
  const [packages, setPackages] = useState<IpdPackage[]>([]);
  const [chosen, setChosen] = useState('');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  useEffect(() => { if (canSet) listIpdPackages().then((r) => setPackages((r.data as IpdPackage[]).filter((p) => p.active))).catch(() => setPackages([])); }, [canSet]);
  const p = bill.stayPackage;
  const run = (f: () => Promise<{ data: unknown }>, text: string) => f().then((r) => { onChange(r.data as RunningBill); setMsg({ ok: true, text }); }).catch((x) => setMsg({ ok: false, text: packageProblem(x, lang) }));
  if (!p && !canSet) return null;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('pkTitle', lang)}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {p ? (
        <>
          <p><strong>{p.name}</strong> · ₹{p.price} · {fill(t('pkTerms', lang), { days: String(p.bedDays ?? 0), allowance: p.consumableAllowance })}</p>
          <dl className="figures" aria-label={t('pkFigures', lang)}>
            <dt>{t('pkCovered', lang)}</dt><dd>₹{p.covered}</dd>
            <dt>{t('pkAbsorbed', lang)}</dt><dd>₹{p.absorbed}</dd>
            <dt><strong>{t('pkOutside', lang)}</strong></dt><dd><strong>₹{p.outside}</strong></dd>
          </dl>
          {p.lines.length === 0 ? <p className="muted">{t('pkAllInside', lang)}</p> : (
            <ul className="note-versions" aria-label={t('pkOutsideList', lang)}>
              {p.lines.map((l) => <OutsideRow key={l.chargeId} lang={lang} admissionId={bill.admissionId} line={l} canAbsorb={canAbsorb}
                onDone={(b) => { onChange(b); setMsg({ ok: true, text: fill(t('pkAbsorbedMsg', lang), { item: l.description }) }); }}
                onError={(x) => setMsg({ ok: false, text: packageProblem(x, lang) })} />)}
            </ul>
          )}
          {canSet && <div className="actions"><button type="button" className="btn ghost" onClick={() => void run(() => removeIpdPackage(bill.admissionId), t('pkRemoved', lang))}>{fill(t('pkRemove', lang), { name: p.name })}</button></div>}
        </>
      ) : packages.length === 0 ? <p className="muted">{t('pkNoneSetUp', lang)}</p> : (
        <form className="actions" onSubmit={(e) => { e.preventDefault(); if (chosen) void run(() => applyIpdPackage(bill.admissionId, { packageId: chosen }), t('pkApplied', lang)); }} aria-label={t('pkApplyTitle', lang)}>
          <label htmlFor={`${id}-p`} className="sr-only">{t('pkChoose', lang)}</label>
          <select id={`${id}-p`} value={chosen} onChange={(e) => setChosen(e.target.value)}>
            <option value="">{t('pkChoose', lang)}</option>
            {packages.map((x) => <option key={x.id} value={x.id}>{x.name} · ₹{x.price}</option>)}
          </select>
          <button type="submit" className="btn" disabled={!chosen}>{t('pkApply', lang)}</button>
        </form>
      )}
    </section>
  );
}

function OutsideRow({ lang, admissionId, line, canAbsorb, onDone, onError }: {
  lang: Lang; admissionId: string; line: NonNullable<RunningBill['stayPackage']>['lines'][number]; canAbsorb: boolean; onDone: (b: RunningBill) => void; onError: (x: unknown) => void;
}) {
  const [asking, setAsking] = useState(false);
  const [reason, setReason] = useState('');
  const [err, setErr] = useState('');
  const id = useId();
  return (
    <li aria-label={line.description}>
      <span>{line.description} · ₹{line.outside}{line.absorbed ? ` · ${fill(t('pkAbsorbedBy', lang), { who: line.absorbedBy ?? '', reason: line.absorbedReason ?? '' })}` : ` · ${t('pkPatientPays', lang)}`}</span>
      {canAbsorb && !line.absorbed && (!asking
        ? <button type="button" className="btn ghost" onClick={() => setAsking(true)}>{fill(t('pkAbsorb', lang), { item: line.description })}</button>
        : (
          <form className="stack" noValidate aria-label={fill(t('pkAbsorb', lang), { item: line.description })} onSubmit={(e) => {
            e.preventDefault();
            if (reason.trim().length < 3) { setErr(t('cuErrReason', lang)); return; }
            void absorbIpdCharge(admissionId, line.chargeId, { reason: reason.trim() }).then((r) => onDone(r.data as RunningBill)).catch(onError);
          }}>
            <label htmlFor={`${id}-r`}>{t('pkAbsorbWhy', lang)}</label>
            <input id={`${id}-r`} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} />
            {err && <p role="alert" className="notice">{err}</p>}
            <div className="actions"><button type="submit" className="btn">{t('pkAbsorbButton', lang)}</button></div>
          </form>
        ))}
    </li>
  );
}
