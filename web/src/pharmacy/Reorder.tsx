// DEV-039 on the Pharmacy & store screen, handbook 9v: stock alerts (everyone who reads stock), the reorder list by
// supplier with a WhatsApp message and a purchase order (STOCK_ADJUST), and an item's reorder level.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  getReorderList, getStockAlerts, listReorderLevels, placePurchaseOrder, setReorderLevel,
  type Alerts, type Level, type Order, type ReorderGroup, type StockItem,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { dispenseProblem } from './dispense';
import { indianDate, reorderMessage, whatsAppLink } from './reorder';
import { baseUnitText } from './stock';

export function StockAlerts({ lang, stamp }: { lang: Lang; stamp: number }) {
  const [a, setA] = useState<Alerts | null>(null);
  const id = useId();
  useEffect(() => { getStockAlerts().then((r) => setA(r.data as Alerts)).catch(() => setA(null)); }, [stamp]);
  if (!a) return null;
  const none = a.lowStock.length + a.expiring.length + a.expired.length === 0;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('alTitle', lang)}</h2>
      {none ? <p className="muted">{t('alNone', lang)}</p> : <>
        {a.expired.length > 0 && <div className="stack"><h3 className="plain" id={`${id}-x`}>{t('alExpired', lang)}</h3>
          <ul className="note-versions" aria-labelledby={`${id}-x`}>{a.expired.map((e) => <li key={`${e.batchId}-${e.locationId}`}><span className="flag critical">
            {fill(t('alBatchLine', lang), { item: e.itemName, batch: e.batchNo, loc: e.locationName, qty: e.qty, unit: baseUnitText(e.baseUnit, lang), date: e.expiryDate })}</span></li>)}</ul></div>}
        {a.lowStock.length > 0 && <div className="stack"><h3 className="plain" id={`${id}-l`}>{t('alLow', lang)}</h3>
          <ul className="note-versions" aria-labelledby={`${id}-l`}>{a.lowStock.map((l) => <li key={l.itemId}>
            {fill(t('alLowLine', lang), { item: l.itemName, n: l.onHand, min: l.minUnits, unit: baseUnitText(l.baseUnit, lang) })}</li>)}</ul></div>}
        {a.expiring.length > 0 && <div className="stack"><h3 className="plain" id={`${id}-e`}>{fill(t('alExpiring', lang), { days: a.expiryAlertDays })}</h3>
          <ul className="note-versions" aria-labelledby={`${id}-e`}>{a.expiring.map((e) => <li key={`${e.batchId}-${e.locationId}`}>
            {fill(t('alBatchLine', lang), { item: e.itemName, batch: e.batchNo, loc: e.locationName, qty: e.qty, unit: baseUnitText(e.baseUnit, lang), date: e.expiryDate })}
            {' · '}{fill(t('alDaysLeft', lang), { n: e.daysLeft })}</li>)}</ul></div>}
      </>}
    </section>
  );
}

export function ReorderList({ lang, stamp }: { lang: Lang; stamp: number }) {
  const [groups, setGroups] = useState<ReorderGroup[] | null>(null);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  const load = useCallback(() => { getReorderList().then((r) => setGroups(r.data as ReorderGroup[])).catch(() => setGroups([])); }, []);
  useEffect(load, [load, stamp]);
  const today = indianDate(new Date());
  const order = async (g: ReorderGroup) => {
    setMsg(null);
    try {
      const o = (await placePurchaseOrder({ supplierId: g.supplierId!, note: t('roNote', lang),
        lines: g.lines.map((l) => ({ itemId: l.itemId, packId: l.orderPackId, qtyPacks: l.orderPacks, rate: l.lastRate ?? undefined })) })).data as Order;
      setMsg({ ok: true, text: fill(t('roPlaced', lang), { number: o.number, supplier: o.supplierName }) });
    } catch (x) { setMsg({ ok: false, text: dispenseProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('roTitle', lang)}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {groups === null ? null : groups.length === 0 ? <p className="muted">{t('roNone', lang)}</p> : groups.map((g) => {
        const text = reorderMessage(g, today, lang);
        const who = g.supplierName ?? t('roNoSupplier', lang);
        return (
          <fieldset key={g.supplierId ?? 'none'} className="calc" aria-label={who}>
            <legend>{who}{g.supplierPhone ? ` · ${g.supplierPhone}` : ''}</legend>
            <ul className="note-versions">
              {g.lines.map((l) => <li key={l.itemId}>{fill(t('roLine', lang), { item: l.itemName, n: l.onHand, min: l.minUnits, unit: baseUnitText(l.baseUnit, lang),
                packs: l.orderPacks, pack: l.orderPackName, used: l.used30Days })}{l.lastRate ? ` · ${fill(t('roRate', lang), { rate: l.lastRate, pack: l.orderPackName })}` : ''}</li>)}
            </ul>
            <div className="actions">
              <a className="btn" href={whatsAppLink(g.supplierPhone, text)} target="_blank" rel="noopener noreferrer">{fill(t('roShare', lang), { who })}</a>
              <button type="button" className="btn ghost" onClick={() => { void navigator.clipboard?.writeText(text); setMsg({ ok: true, text: t('roCopied', lang) }); }}>{t('roCopy', lang)}</button>
              {g.supplierId && <button type="button" className="btn ghost" onClick={() => void order(g)}>{fill(t('roPlace', lang), { who })}</button>}
            </div>
          </fieldset>
        );
      })}
    </section>
  );
}

/** An item's reorder level at the working branch, inside its detail (STOCK_ADJUST). */
export function ReorderLevelForm({ lang, item, onSaved }: { lang: Lang; item: StockItem; onSaved: () => void }) {
  const packs = item.packs.filter((p) => p.active);
  const [f, setF] = useState({ min: '', target: '', pack: packs[packs.length - 1]?.id ?? '' });
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  useEffect(() => {
    listReorderLevels().then((r) => {
      const l = (r.data as Level[]).find((x) => x.itemId === item.id);
      if (l) setF({ min: String(l.minUnits), target: String(l.targetUnits), pack: l.orderPackId });
    }).catch(() => undefined);
  }, [item.id]);
  const unit = baseUnitText(item.baseUnit, lang);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const min = Number(f.min || '0'), target = Number(f.target || '0');
    if (!Number.isInteger(min) || !Number.isInteger(target) || min < 0 || target < min || (min > 0 && target === min)) { setMsg({ ok: false, text: t('roLevelBad', lang) }); return; }
    try { await setReorderLevel(item.id, { minUnits: min, targetUnits: target, orderPackId: f.pack }); setMsg({ ok: true, text: t(min === 0 ? 'roLevelOff' : 'savedChanges', lang) }); onSaved(); }
    catch (x) { setMsg({ ok: false, text: dispenseProblem(x, lang) }); }
  };
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={`${t('roLevel', lang)}: ${item.name}`}>
      <h3 className="plain">{t('roLevel', lang)}</h3>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-m`}>{fill(t('roMin', lang), { unit })}</label><input id={`${id}-m`} inputMode="numeric" value={f.min} onChange={(e) => setF({ ...f, min: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-t`}>{fill(t('roTarget', lang), { unit })}</label><input id={`${id}-t`} inputMode="numeric" value={f.target} onChange={(e) => setF({ ...f, target: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-p`}>{t('roPack', lang)}</label>
          <select id={`${id}-p`} value={f.pack} onChange={(e) => setF({ ...f, pack: e.target.value })}>{packs.map((p) => <option key={p.id} value={p.id}>{p.name} ({p.units})</option>)}</select></div>
      </div>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <div className="actions"><button type="submit" className="btn">{t('roSaveLevel', lang)}</button></div>
    </form>
  );
}
