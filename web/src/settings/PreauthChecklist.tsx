// DEV-071 the hospital's pre-authorisation papers (handbook 9aw): for every payer or for one. Until the hospital adds
// its own, the standard papers are shown and used; adding the first paper saves them so they can be changed too.
// CLAIM_MANAGE; a stay keeps the copy it took when its pre-authorisation started.
import { useEffect, useId, useState, type FormEvent } from 'react';
import { addPreauthChecklistItem, changePreauthChecklistItem, listPayers, listPreauthChecklist, type Payer, type PreauthDocumentItem } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { finalBillProblem } from '../ipd/finalBill';

const UNSAVED = '00000000-0000-0000-0000-000000000000';

export function PreauthChecklist({ lang }: { lang: Lang }) {
  const [list, setList] = useState<PreauthDocumentItem[] | null>(null);
  const [payers, setPayers] = useState<Payer[]>([]);
  const [f, setF] = useState({ payer: '', name: '', required: true });
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  useEffect(() => {
    listPreauthChecklist().then((r) => setList(r.data as PreauthDocumentItem[])).catch(() => setList(null));
    listPayers().then((r) => setPayers(r.data as Payer[])).catch(() => setPayers([]));
  }, []);
  if (!list) return null;
  const run = async (f2: () => Promise<{ data: unknown }>, ok: string) => {
    try { setList((await f2()).data as PreauthDocumentItem[]); setMsg({ ok: true, text: ok }); return true; }
    catch (x) { setMsg({ ok: false, text: finalBillProblem(x, lang) }); return false; }
  };
  const add = async (e: FormEvent) => {
    e.preventDefault();
    if (f.name.trim().length < 2) { setMsg({ ok: false, text: t('paErrPaper', lang) }); return; }
    if (await run(() => addPreauthChecklistItem({ payerId: f.payer || undefined, name: f.name.trim(), required: f.required }), t('saved', lang)))
      setF({ ...f, name: '' });
  };
  const standard = list.every((i) => i.id === UNSAVED);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('ckTitle', lang)}</h2>
      <p className="muted">{t(standard ? 'ckStandard' : 'ckLead', lang)}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <ul className="note-versions" aria-label={t('ckTitle', lang)}>
        {list.map((i, n) => (
          <li key={i.id === UNSAVED ? `s${n}` : i.id}>
            <span>{i.name} · {i.payerName ?? t('ckAllPayers', lang)} · {t(i.required ? 'ckRequired' : 'paOptional', lang)}{i.active ? '' : ` · ${t('paOff', lang)}`}</span>
            {i.id !== UNSAVED && <button type="button" className="btn ghost"
              onClick={() => void run(() => changePreauthChecklistItem(i.id, { active: !i.active, required: i.required }), t('saved', lang))}>
              {fill(t(i.active ? 'paTurnOff' : 'paTurnOn', lang), { name: i.name })}</button>}
          </li>
        ))}
      </ul>
      <form className="stack lab-form" noValidate onSubmit={(e) => void add(e)} aria-label={t('ckAdd', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-n`}>{t('paPaperName', lang)}</label><input id={`${id}-n`} maxLength={120} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-p`}>{t('ckFor', lang)}</label>
            <select id={`${id}-p`} value={f.payer} onChange={(e) => setF({ ...f, payer: e.target.value })}>
              <option value="">{t('ckAllPayers', lang)}</option>
              {payers.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select></div>
        </div>
        <label><input type="checkbox" checked={f.required} onChange={(e) => setF({ ...f, required: e.target.checked })} /> {t('ckIsRequired', lang)}</label>
        <div className="actions"><button type="submit" className="btn">{t('ckAdd', lang)}</button></div>
      </form>
    </section>
  );
}
