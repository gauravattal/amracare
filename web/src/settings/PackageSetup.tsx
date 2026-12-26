// DEV-058 in-patient packages in Settings (handbook 9ar): a fixed price for a stay with so many bed days (in the bed
// classes named, or any), included items and an allowance for other consumables. SETTINGS_MANAGE; the server checks
// again. A stay that already has a package keeps the terms it was given.
import { useEffect, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import { listBedClasses, listIpdPackages, saveIpdPackage, type BedClass, type IpdPackage, type StockItem } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { ItemPicker } from '../pharmacy/Indents';

const RUPEES = /^\d{1,8}(\.\d{1,2})?$/;
type Inc = { itemId: string; name: string; units: string };
const blank = { code: '', name: '', price: '', tax: 'EXEMPT', sac: '', days: '', allowance: '0' };

export function PackageSetup({ lang }: { lang: Lang }) {
  const [list, setList] = useState<IpdPackage[] | null>(null);
  const [classes, setClasses] = useState<BedClass[]>([]);
  const [f, setF] = useState(blank);
  const [chosen, setChosen] = useState<string[]>([]);
  const [items, setItems] = useState<Inc[]>([]);
  const [picking, setPicking] = useState<StockItem | null>(null);
  const [editing, setEditing] = useState<IpdPackage | null>(null);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const load = () => listIpdPackages().then((r) => setList(r.data as IpdPackage[])).catch(() => setList(null));
  useEffect(() => { load(); listBedClasses().then((r) => setClasses(r.data as BedClass[])).catch(() => setClasses([])); }, []);
  if (!list) return null;
  const edit = (p: IpdPackage) => {
    setEditing(p);
    setF({ code: p.code, name: p.name, price: p.price, tax: p.taxCategory, sac: p.sacCode ?? '', days: String(p.bedDays ?? 0), allowance: p.consumableAllowance });
    setChosen(p.bedClassIds); setItems(p.items.map((i) => ({ itemId: i.itemId, name: i.itemName ?? '', units: String(i.units) }))); setMsg(null);
  };
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const days = Number(f.days);
    if (!/^[A-Z0-9-]{2,20}$/.test(f.code.trim()) || f.name.trim().length < 2 || !RUPEES.test(f.price.trim()) || !RUPEES.test(f.allowance.trim())
      || !Number.isInteger(days) || days < 0 || days > 365 || (f.sac.trim() && !/^\d{4,8}$/.test(f.sac.trim()))
      || items.some((i) => !/^\d+$/.test(i.units) || Number(i.units) < 1)) { setMsg({ ok: false, text: t('pkErrForm', lang) }); return; }
    try {
      const p = (await saveIpdPackage({ code: f.code.trim(), name: f.name.trim(), price: f.price.trim(), taxCategory: f.tax, sacCode: f.sac.trim() || undefined, bedDays: days,
        bedClassIds: chosen, consumableAllowance: f.allowance.trim(), items: items.map((i) => ({ itemId: i.itemId, units: Number(i.units) })),
        version: editing?.version })).data as IpdPackage;
      setMsg({ ok: true, text: fill(t('pkSaved', lang), { name: p.name }) });
      setEditing(null); setF(blank); setChosen([]); setItems([]); load();
    } catch (x) {
      setMsg({ ok: false, text: x instanceof ApiProblem && x.code === 'package-changed' ? t('errDrugChanged', lang) : x instanceof ApiProblem && x.code === 'consumable-only' ? t('cuErrMedicine', lang) : t('errGeneric', lang) });
    }
  };
  return (
    <section aria-labelledby="packages-h">
      <h2 id="packages-h">{t('pkSetupTitle', lang)}</h2>
      <p className="muted">{t('pkSetupLead', lang)}</p>
      {list.length === 0 ? <p className="muted">{t('pkNoneYet', lang)}</p> : (
        <ul className="note-versions" aria-label={t('pkSetupTitle', lang)}>
          {list.map((p) => (
            <li key={p.id}>
              <span><strong>{p.name}</strong> ({p.code}) · ₹{p.price} · {fill(t('pkTerms', lang), { days: String(p.bedDays ?? 0), allowance: p.consumableAllowance })}
                {p.bedClassNames.length ? ` · ${p.bedClassNames.join(', ')}` : ` · ${t('pkAnyClass', lang)}`}{p.items.length ? ` · ${p.items.map((i) => `${i.itemName} ×${i.units}`).join(', ')}` : ''}</span>
              <button type="button" className="btn ghost" onClick={() => edit(p)}>{fill(t('pkEdit', lang), { name: p.name })}</button>
            </li>
          ))}
        </ul>
      )}
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <form className="stack-gap" noValidate onSubmit={(e) => void save(e)} aria-label={editing ? fill(t('pkEdit', lang), { name: editing.name }) : t('pkNew', lang)}>
        <h3 className="plain">{editing ? fill(t('pkEdit', lang), { name: editing.name }) : t('pkNew', lang)}</h3>
        <div className="rx-grid">
          <div className="field"><label htmlFor="pk-code">{t('pkCode', lang)}</label><input id="pk-code" value={f.code} disabled={!!editing} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} /></div>
          <div className="field"><label htmlFor="pk-name">{t('pkName', lang)}</label><input id="pk-name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
          <div className="field"><label htmlFor="pk-price">{t('pkPrice', lang)}</label><input id="pk-price" inputMode="decimal" value={f.price} onChange={(e) => setF({ ...f, price: e.target.value })} /></div>
          <div className="field"><label htmlFor="pk-tax">{t('pkTax', lang)}</label>
            <select id="pk-tax" value={f.tax} onChange={(e) => setF({ ...f, tax: e.target.value })}>
              {['EXEMPT', 'GST_5', 'GST_12', 'GST_18'].map((x) => <option key={x} value={x}>{x === 'EXEMPT' ? t('pkExempt', lang) : x.replace('GST_', 'GST ') + '%'}</option>)}</select></div>
          <div className="field"><label htmlFor="pk-sac">{t('pkSac', lang)}</label><input id="pk-sac" inputMode="numeric" value={f.sac} onChange={(e) => setF({ ...f, sac: e.target.value })} /></div>
          <div className="field"><label htmlFor="pk-days">{t('pkDays', lang)}</label><input id="pk-days" inputMode="numeric" value={f.days} onChange={(e) => setF({ ...f, days: e.target.value })} /></div>
          <div className="field"><label htmlFor="pk-allow">{t('pkAllowance', lang)}</label><input id="pk-allow" inputMode="decimal" value={f.allowance} onChange={(e) => setF({ ...f, allowance: e.target.value })} /></div>
        </div>
        {classes.length > 0 && (
          <fieldset className="choices"><legend>{t('pkClasses', lang)}</legend>
            {classes.map((c) => <label key={c.id} className="choice"><input type="checkbox" checked={chosen.includes(c.id)}
              onChange={(e) => setChosen(e.target.checked ? [...chosen, c.id] : chosen.filter((x) => x !== c.id))} /> {c.name}</label>)}
          </fieldset>
        )}
        <fieldset className="choices"><legend>{t('pkItems', lang)}</legend>
          {items.map((i, n) => (
            <div key={i.itemId} className="actions">
              <label htmlFor={`pk-it-${n}`}>{fill(t('pkUnitsOf', lang), { item: i.name })}</label>
              <input id={`pk-it-${n}`} className="qty" inputMode="numeric" value={i.units} onChange={(e) => setItems(items.map((x) => x.itemId === i.itemId ? { ...x, units: e.target.value } : x))} />
              <button type="button" className="btn ghost" onClick={() => setItems(items.filter((x) => x.itemId !== i.itemId))}>{fill(t('pkDropItem', lang), { item: i.name })}</button>
            </div>
          ))}
          <ItemPicker lang={lang} label={t('pkAddItem', lang)} value={picking} onPick={(it) => {
            if (it && !items.some((x) => x.itemId === it.id)) setItems([...items, { itemId: it.id, name: it.name, units: '1' }]);
            setPicking(null);
          }} />
        </fieldset>
        <div className="actions">
          <button type="submit" className="btn">{t('pkSave', lang)}</button>
          {editing && <button type="button" className="btn ghost" onClick={() => { setEditing(null); setF(blank); setChosen([]); setItems([]); }}>{t('cancel', lang)}</button>}
        </div>
      </form>
    </section>
  );
}
