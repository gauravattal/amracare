// DEV-060 the stay's pre-authorisation (handbook 9at): start it with a payer and the policy number, then record each
// answer from the payer (an approval, an enhancement with the new total, or a rejection). Answers are never changed;
// the latest counts for the final bill. CLAIM_MANAGE records; BILL_CREATE sees.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  type Coverage, getPreauth, listPatientCoverage, listPayers, recordPreauthDecision, startPreauth, type Payer, type Preauth as PreauthT,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { coverLine } from '../claims/coverage';
import { approvedRupees, finalBillProblem } from './finalBill';
import { istTime } from './round';

export function Preauth({ lang, admissionId, patientId, permissions, locked, onChange }: {
  lang: Lang; admissionId: string; patientId?: string; permissions: readonly string[]; locked?: boolean; onChange?: () => void;
}) {
  const [pa, setPa] = useState<PreauthT | null | undefined>(undefined);
  const [payers, setPayers] = useState<Payer[]>([]);
  const [start, setStart] = useState({ cover: '', payer: '', policy: '' });
  const [covers, setCovers] = useState<Coverage[]>([]);   // DEV-070: the patient's current covers
  const [d, setD] = useState({ status: 'APPROVED' as 'APPROVED' | 'REJECTED', amount: '', reference: '', note: '' });
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  const can = permissions.includes('CLAIM_MANAGE');
  const load = useCallback(() => {
    getPreauth(admissionId).then((r) => setPa(r.status === 200 ? (r.data as PreauthT) : null)).catch(() => setPa(null));
  }, [admissionId]);
  useEffect(load, [load]);
  useEffect(() => {
    if (!can || !patientId) return;
    listPatientCoverage(patientId).then((r) => {
      const now = (r.data as Coverage[]).filter((c) => c.state === 'CURRENT');
      setCovers(now);
      if (now.length > 0) setStart((s) => ({ ...s, cover: s.cover || now[0].id }));
    }).catch(() => setCovers([]));
  }, [can, patientId]);
  useEffect(() => { if (can) listPayers().then((r) => setPayers((r.data as Payer[]).filter((p) => p.active))).catch(() => setPayers([])); }, [can]);
  if (pa === undefined || (pa === null && !can)) return null;

  const begin = async (e: FormEvent) => {
    e.preventDefault();
    const fromCover = start.cover !== '' && start.cover !== 'other';
    if (!fromCover && (!start.payer || !start.policy.trim())) { setMsg({ ok: false, text: t('paErrStart', lang) }); return; }
    try {
      const body = fromCover ? { coverageId: start.cover } : { payerId: start.payer, policyNumber: start.policy.trim() };
      setPa((await startPreauth(admissionId, body)).data as PreauthT); setMsg({ ok: true, text: t('paStarted', lang) }); onChange?.(); }
    catch (x) { setMsg({ ok: false, text: finalBillProblem(x, lang) }); }
  };
  const decide = async (e: FormEvent) => {
    e.preventDefault();
    const amount = d.status === 'REJECTED' ? '0' : approvedRupees(d.amount);
    if (amount === null || (d.status === 'APPROVED' && amount === '0')) { setMsg({ ok: false, text: t('paErrAmount', lang) }); return; }
    if (!d.reference.trim()) { setMsg({ ok: false, text: t('paErrReference', lang) }); return; }
    try {
      setPa((await recordPreauthDecision(admissionId, { status: d.status, approvedRupees: amount, reference: d.reference.trim(), note: d.note.trim() || undefined })).data as PreauthT);
      setD({ status: 'APPROVED', amount: '', reference: '', note: '' });
      setMsg({ ok: true, text: t('paRecorded', lang) }); onChange?.();
    } catch (x) { setMsg({ ok: false, text: finalBillProblem(x, lang) }); }
  };

  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('paTitle', lang)}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {pa === null ? (
        payers.length === 0 && covers.length === 0 ? <p className="muted">{t('paNoPayers', lang)}</p> : (
          <form className="stack lab-form" noValidate onSubmit={(e) => void begin(e)} aria-label={t('paStart', lang)}>
            {covers.length > 0 && <div className="field"><label htmlFor={`${id}-c`}>{t('paFromCover', lang)}</label>
              <select id={`${id}-c`} value={start.cover} onChange={(e) => setStart({ ...start, cover: e.target.value })}>
                {covers.map((c) => <option key={c.id} value={c.id}>{coverLine(c, lang)}</option>)}
                <option value="other">{t('paOtherPayer', lang)}</option>
              </select></div>}
            {(covers.length === 0 || start.cover === 'other') && <div className="rx-grid">
              <div className="field"><label htmlFor={`${id}-p`}>{t('paPayer', lang)}</label>
                <select id={`${id}-p`} value={start.payer} onChange={(e) => setStart({ ...start, payer: e.target.value })}>
                  <option value="">{t('blChoose', lang)}</option>
                  {payers.map((p) => <option key={p.id} value={p.id}>{p.name} · {t(`paKind${p.kind}` as Key, lang)}</option>)}
                </select></div>
              <div className="field"><label htmlFor={`${id}-n`}>{t('paPolicy', lang)}</label><input id={`${id}-n`} maxLength={40} value={start.policy} onChange={(e) => setStart({ ...start, policy: e.target.value })} /></div>
            </div>}
            <div className="actions"><button type="submit" className="btn">{t('paStart', lang)}</button></div>
          </form>
        )
      ) : (
        <>
          <p><strong>{pa.payer.name}</strong> · {t('paPolicy', lang)} {pa.policyNumber} · {fill(t('paApprovedNow', lang), { amount: pa.approved })}</p>
          {pa.decisions.length === 0 ? <p className="notice">{t('paWaiting', lang)}</p> : (
            <ol className="note-versions" aria-label={t('paAnswers', lang)}>
              {pa.decisions.map((x) => <li key={x.id}>{t(x.status === 'APPROVED' ? 'paApproved' : 'paRejected', lang)} · ₹{x.approved} · {x.reference}
                {x.note ? ` · ${x.note}` : ''} · {x.recordedBy} · {istTime(x.recordedAt)}</li>)}
            </ol>
          )}
          {can && !locked && (
            <form className="stack lab-form" noValidate onSubmit={(e) => void decide(e)} aria-label={t('paRecord', lang)}>
              <div className="rx-grid">
                <div className="field"><label htmlFor={`${id}-s`}>{t('paAnswer', lang)}</label>
                  <select id={`${id}-s`} value={d.status} onChange={(e) => setD({ ...d, status: e.target.value as 'APPROVED' | 'REJECTED' })}>
                    <option value="APPROVED">{t('paApproved', lang)}</option><option value="REJECTED">{t('paRejected', lang)}</option>
                  </select></div>
                {d.status === 'APPROVED' && <div className="field"><label htmlFor={`${id}-a`}>{t('paAmount', lang)}</label><input id={`${id}-a`} inputMode="numeric" value={d.amount} onChange={(e) => setD({ ...d, amount: e.target.value })} /></div>}
                <div className="field"><label htmlFor={`${id}-r`}>{t('paReference', lang)}</label><input id={`${id}-r`} maxLength={60} value={d.reference} onChange={(e) => setD({ ...d, reference: e.target.value })} /></div>
                <div className="field"><label htmlFor={`${id}-o`}>{t('paNote', lang)}</label><input id={`${id}-o`} maxLength={300} value={d.note} onChange={(e) => setD({ ...d, note: e.target.value })} /></div>
              </div>
              <div className="actions"><button type="submit" className="btn">{t('paRecord', lang)}</button></div>
            </form>
          )}
        </>
      )}
    </section>
  );
}
