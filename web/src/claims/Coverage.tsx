// DEV-070 a patient's coverage (handbook 9av): insurance, government schemes and company cover. Shown on the patient's
// record at registration (where the desk adds or ends a cover) and when admitting (read-only). Covers are never
// edited: a lapsed or wrong one is ended with a reason, and a new one added.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  addPatientCoverage, endPatientCoverage, listPatientCoverage, listPayerPlans, listPayers,
  type Coverage, type NewCoverage, type Payer, type PayerPlan,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { coverageProblem, coverLine, wholeRupees } from './coverage';

const RELATIONS = ['SELF', 'SPOUSE', 'CHILD', 'PARENT', 'OTHER'] as const;

function StateTag({ c, lang }: { c: Coverage; lang: Lang }) {
  return <span className={c.state === 'CURRENT' ? 'pill' : 'pill warn'}>{t(`cvState${c.state}` as Key, lang)}</span>;
}

export function useCoverage(patientId: string, all = false) {
  const [list, setList] = useState<Coverage[] | null>(null);
  const load = useCallback(() => {
    listPatientCoverage(patientId, all ? { all: true } : undefined).then((r) => setList(r.data as Coverage[])).catch(() => setList(null));
  }, [patientId, all]);
  useEffect(load, [load]);
  return { list, load };
}

/** At admission: the patient's covers, read-only, so the desk knows who may pay. */
export function CoverageSummary({ lang, patientId }: { lang: Lang; patientId: string }) {
  const { list } = useCoverage(patientId);
  const id = useId();
  if (!list) return null;
  return (
    <section className="stack" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`}>{t('cvTitle', lang)}</h3>
      {list.length === 0 ? <p className="muted">{t('cvNone', lang)}</p> : (
        <ul className="note-versions" aria-labelledby={`${id}-h`}>
          {list.map((c) => <li key={c.id}><span>{coverLine(c, lang)}</span> <StateTag c={c} lang={lang} /></li>)}
        </ul>
      )}
    </section>
  );
}

/** On the patient's record: the covers, and for the desk the forms to add and end them. */
export function CoveragePanel({ lang, patientId, canChange }: { lang: Lang; patientId: string; canChange: boolean }) {
  const [showEnded, setShowEnded] = useState(false);
  const { list, load } = useCoverage(patientId, showEnded);
  const [adding, setAdding] = useState(false);
  const [ending, setEnding] = useState<Coverage | null>(null);
  const [reason, setReason] = useState('');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  if (!list) return null;
  const end = async (e: FormEvent) => {
    e.preventDefault();
    if (!ending) return;
    if (reason.trim().length < 3) { setMsg({ ok: false, text: t('cvErrReason', lang) }); return; }
    try { await endPatientCoverage(patientId, ending.id, { reason: reason.trim() }); setEnding(null); setReason(''); setMsg({ ok: true, text: t('cvEnded', lang) }); load(); }
    catch (x) { setMsg({ ok: false, text: coverageProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('cvTitle', lang)}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {list.length === 0 ? <p className="muted">{t('cvNone', lang)}</p> : (
        <ul className="note-versions" aria-label={t('cvTitle', lang)}>
          {list.map((c) => (
            <li key={c.id}>
              <span>{coverLine(c, lang)} <StateTag c={c} lang={lang} />
                {c.endedReason && <span className="muted small"> · {fill(t('cvEndedBy', lang), { name: c.endedBy ?? '', reason: c.endedReason })}</span>}</span>
              {canChange && c.state !== 'ENDED' && <button type="button" className="btn ghost" onClick={() => { setEnding(c); setMsg(null); }}>
                {fill(t('cvEnd', lang), { payer: c.payerName })}</button>}
            </li>
          ))}
        </ul>
      )}
      {ending && (
        <form className="stack lab-form" noValidate onSubmit={(e) => void end(e)} aria-label={fill(t('cvEnd', lang), { payer: ending.payerName })}>
          <div className="field"><label htmlFor={`${id}-r`}>{t('cvReason', lang)}</label>
            <input id={`${id}-r`} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} /></div>
          <div className="actions"><button type="submit" className="btn">{fill(t('cvEnd', lang), { payer: ending.payerName })}</button>
            <button type="button" className="btn ghost" onClick={() => setEnding(null)}>{t('cancel', lang)}</button></div>
        </form>
      )}
      <div className="actions">
        {canChange && !adding && <button type="button" className="btn" onClick={() => { setAdding(true); setMsg(null); }}>{t('cvAdd', lang)}</button>}
        <button type="button" className="btn ghost" aria-pressed={showEnded} onClick={() => setShowEnded(!showEnded)}>{t('cvShowEnded', lang)}</button>
      </div>
      {adding && <AddCoverage lang={lang} patientId={patientId} onCancel={() => setAdding(false)}
        onDone={() => { setAdding(false); setMsg({ ok: true, text: t('cvAdded', lang) }); load(); }} />}
    </section>
  );
}

function AddCoverage({ lang, patientId, onCancel, onDone }: { lang: Lang; patientId: string; onCancel: () => void; onDone: () => void }) {
  const [payers, setPayers] = useState<Payer[]>([]);
  const [plans, setPlans] = useState<PayerPlan[]>([]);
  const [f, setF] = useState({ payer: '', plan: '', member: '', relation: 'SELF' as NewCoverage['relation'], holder: '', from: '', to: '', sum: '' });
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  useEffect(() => { listPayers().then((r) => setPayers((r.data as Payer[]).filter((p) => p.active))).catch(() => setPayers([])); }, []);
  useEffect(() => {
    if (!f.payer) { setPlans([]); return; }
    listPayerPlans(f.payer).then((r) => setPlans((r.data as PayerPlan[]).filter((p) => p.active))).catch(() => setPlans([]));
  }, [f.payer]);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const sum = wholeRupees(f.sum);
    if (!f.payer || !f.member.trim()) { setErr(t('cvErrNeed', lang)); return; }
    if (f.relation !== 'SELF' && f.holder.trim().length < 2) { setErr(t('cvErrHolder', lang)); return; }
    if (sum === null) { setErr(t('cvErrSum', lang)); return; }
    try {
      await addPatientCoverage(patientId, { payerId: f.payer, planId: f.plan || undefined, memberNumber: f.member.trim(), relation: f.relation,
        holderName: f.relation === 'SELF' ? undefined : f.holder.trim(), validFrom: f.from || undefined, validTo: f.to || undefined, sumInsuredRupees: sum });
      onDone();
    } catch (x) { setErr(coverageProblem(x, lang)); }
  };
  if (payers.length === 0) return <p className="muted">{t('paNoPayers', lang)}</p>;
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('cvAdd', lang)}>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-p`}>{t('paPayer', lang)}</label>
          <select id={`${id}-p`} value={f.payer} onChange={(e) => setF({ ...f, payer: e.target.value, plan: '' })}>
            <option value="">{t('blChoose', lang)}</option>
            {payers.map((p) => <option key={p.id} value={p.id}>{p.name} · {t(`paKind${p.kind}` as Key, lang)}</option>)}
          </select></div>
        {plans.length > 0 && <div className="field"><label htmlFor={`${id}-l`}>{t('cvPlan', lang)}</label>
          <select id={`${id}-l`} value={f.plan} onChange={(e) => setF({ ...f, plan: e.target.value })}>
            <option value="">{t('cvPlanUnknown', lang)}</option>
            {plans.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select></div>}
        <div className="field"><label htmlFor={`${id}-m`}>{t('cvMemberNumber', lang)}</label><input id={`${id}-m`} maxLength={40} value={f.member} onChange={(e) => setF({ ...f, member: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-w`}>{t('cvWhose', lang)}</label>
          <select id={`${id}-w`} value={f.relation} onChange={(e) => setF({ ...f, relation: e.target.value as NewCoverage['relation'] })}>
            {RELATIONS.map((r) => <option key={r} value={r}>{t(`cvWhose${r}` as Key, lang)}</option>)}
          </select></div>
        {f.relation !== 'SELF' && <div className="field"><label htmlFor={`${id}-h`}>{t('cvHolder', lang)}</label><input id={`${id}-h`} maxLength={120} value={f.holder} onChange={(e) => setF({ ...f, holder: e.target.value })} /></div>}
        <div className="field"><label htmlFor={`${id}-f`}>{t('cvFrom', lang)}</label><input id={`${id}-f`} type="date" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-t`}>{t('cvTo', lang)}</label><input id={`${id}-t`} type="date" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-s`}>{t('cvSumInsured', lang)}</label><input id={`${id}-s`} inputMode="numeric" value={f.sum} onChange={(e) => setF({ ...f, sum: e.target.value })} /></div>
      </div>
      <div className="actions"><button type="submit" className="btn primary">{t('cvSave', lang)}</button>
        <button type="button" className="btn ghost" onClick={onCancel}>{t('cancel', lang)}</button></div>
    </form>
  );
}
