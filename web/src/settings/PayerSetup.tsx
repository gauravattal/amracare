// DEV-060 payers in Settings (handbook 9at): the insurers, TPAs, government schemes and companies that pay for stays.
// CLAIM_MANAGE; the server checks again. A payer is turned off, never deleted (its pre-authorisations keep it).
import { useEffect, useId, useState, type FormEvent } from 'react';
import { addPayer, listPayers, setPayerActive, type Payer } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { finalBillProblem } from '../ipd/finalBill';

type PayerKind = Payer['kind'];
const KINDS: PayerKind[] = ['INSURER', 'TPA', 'SCHEME', 'CORPORATE'];

export function PayerSetup({ lang }: { lang: Lang }) {
  const [list, setList] = useState<Payer[] | null>(null);
  const [f, setF] = useState({ name: '', kind: 'INSURER' as PayerKind });
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  const load = () => listPayers().then((r) => setList(r.data as Payer[])).catch(() => setList(null));
  useEffect(() => { load(); }, []);
  if (!list) return null;
  const add = async (e: FormEvent) => {
    e.preventDefault();
    if (f.name.trim().length < 2) { setMsg({ ok: false, text: t('paErrName', lang) }); return; }
    try { await addPayer({ name: f.name.trim(), kind: f.kind }); setF({ name: '', kind: f.kind }); setMsg({ ok: true, text: t('saved', lang) }); load(); }
    catch (x) { setMsg({ ok: false, text: finalBillProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('paPayers', lang)}</h2>
      <p className="muted">{t('paPayersLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {list.length > 0 && (
        <ul className="note-versions" aria-label={t('paPayers', lang)}>
          {list.map((p) => (
            <li key={p.id}><span>{p.name} · {t(`paKind${p.kind}` as Key, lang)}{p.active ? '' : ` · ${t('paOff', lang)}`}</span>
              <button type="button" className="btn ghost" onClick={() => void setPayerActive(p.id, { active: !p.active }).then(load).catch((x) => setMsg({ ok: false, text: finalBillProblem(x, lang) }))}>
                {fill(t(p.active ? 'paTurnOff' : 'paTurnOn', lang), { name: p.name })}</button></li>
          ))}
        </ul>
      )}
      <form className="stack lab-form" noValidate onSubmit={(e) => void add(e)} aria-label={t('paAdd', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-n`}>{t('paName', lang)}</label><input id={`${id}-n`} maxLength={120} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-k`}>{t('paKind', lang)}</label>
            <select id={`${id}-k`} value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as PayerKind })}>
              {KINDS.map((k) => <option key={k} value={k}>{t(`paKind${k}` as Key, lang)}</option>)}
            </select></div>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('paAdd', lang)}</button></div>
      </form>
    </section>
  );
}
