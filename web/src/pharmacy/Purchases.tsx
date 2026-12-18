// DEV-035 purchases on the Pharmacy & store screen (STOCK_ADJUST), handbook 9s: suppliers, receiving a supplier's
// invoice (GRN) line by line with batch, expiry, MRP, free packs, discount and GST, and recent receipts with
// Print labels (EC-31). Purchase orders are kept through the API for now (handbook 16.3).
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { apiBlob } from '../api/client';
import {
  addSupplier, listGrns, listStockLocations, listSuppliers, receiveGoods, searchStockItems,
  type Grn, type Location, type StockItem, type Supplier,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { lineAmount, lineError, purchaseProblem, rupeesText, type LineDraft } from './purchases';

export function Purchases({ lang, onStock }: { lang: Lang; onStock: () => void }) {
  const [suppliers, setSuppliers] = useState<Supplier[]>([]);
  const [grns, setGrns] = useState<Grn[] | null>(null);
  const loadSuppliers = useCallback(() => { listSuppliers({}).then((r) => setSuppliers(r.data as Supplier[])).catch(() => setSuppliers([])); }, []);
  const loadGrns = useCallback(() => { listGrns().then((r) => setGrns(r.data as Grn[])).catch(() => setGrns([])); }, []);
  useEffect(loadSuppliers, [loadSuppliers]);
  useEffect(loadGrns, [loadGrns]);
  return (
    <>
      <ReceiveGoods lang={lang} suppliers={suppliers} onDone={() => { loadGrns(); onStock(); }} />
      <Receipts lang={lang} list={grns} />
      <Suppliers lang={lang} list={suppliers} onChange={loadSuppliers} />
    </>
  );
}

const emptyLine = (): LineDraft => ({ itemId: '', packId: '', qty: '', free: '', rate: '', discount: '', gst: '', batchNo: '', expiry: '', mrp: '', mrpPackId: '' });

function ReceiveGoods({ lang, suppliers, onDone }: { lang: Lang; suppliers: Supplier[]; onDone: () => void }) {
  const [locations, setLocations] = useState<Location[]>([]);
  const [head, setHead] = useState({ supplierId: '', locationId: '', invoiceNo: '', invoiceDate: new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' }), total: '' });
  const [lines, setLines] = useState<LineDraft[]>([emptyLine()]);
  const [itemsById, setItemsById] = useState<Record<string, StockItem>>({});
  const [msg, setMsg] = useState<{ ok: boolean; text: string; grn?: Grn } | null>(null);
  const id = useId();
  useEffect(() => { listStockLocations({}).then((r) => setLocations((r.data as Location[]).filter((l) => l.active))).catch(() => setLocations([])); }, []);
  const supplierId = head.supplierId || suppliers.find((s) => s.active)?.id || '';
  const locationId = head.locationId || locations[0]?.id || '';
  const setLine = (i: number, l: Partial<LineDraft>) => setLines((ls) => ls.map((x, n) => (n === i ? { ...x, ...l } : x)));
  const pick = (i: number, it: StockItem) => {
    setItemsById((m) => ({ ...m, [it.id]: it }));
    const packs = it.packs.filter((p) => p.active);
    setLine(i, { itemId: it.id, packId: packs[packs.length - 1]?.id ?? '', mrpPackId: packs[0]?.id ?? '', gst: String(it.gstRate) });
  };
  const amounts = lines.map((l) => lineAmount(Number(l.qty || '0'), l.rate, l.discount, l.gst));
  const sum = amounts.every((a) => a !== null) ? amounts.reduce<bigint>((s, a) => s + (a ?? 0n), 0n) : null;
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setMsg(null);
    if (!supplierId || !locationId || !head.invoiceNo.trim() || !head.invoiceDate) { setMsg({ ok: false, text: t('errGrnHead', lang) }); return; }
    for (const l of lines) { const bad = lineError(l); if (bad) { setMsg({ ok: false, text: t(bad, lang) }); return; } }
    try {
      const g = (await receiveGoods({ supplierId, locationId, invoiceNo: head.invoiceNo.trim(), invoiceDate: head.invoiceDate, invoiceTotal: head.total.trim() || undefined,
        lines: lines.map((l) => ({ itemId: l.itemId, packId: l.packId, qtyPacks: Number(l.qty || '0'), freePacks: Number(l.free || '0'), rate: l.rate.trim(),
          discountPct: l.discount.trim() || undefined, gstRate: l.gst.trim() || '0', batchNo: l.batchNo.trim(), expiry: l.expiry, mrp: l.mrp.trim(), mrpPackId: l.mrpPackId })) })).data as Grn;
      setMsg({ ok: true, text: fill(t('grnDone', lang), { number: g.number, total: g.total, labels: g.labelCount }), grn: g });
      setLines([emptyLine()]); setHead({ ...head, invoiceNo: '', total: '' }); onDone();
    } catch (x) { setMsg({ ok: false, text: purchaseProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('grnTitle', lang)}</h2>
      <p className="muted small">{t('grnNote', lang)}</p>
      <form className="stack" noValidate onSubmit={(e) => void submit(e)} aria-label={t('grnTitle', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-s`}>{t('grnSupplier', lang)}</label>
            <select id={`${id}-s`} value={supplierId} onChange={(e) => setHead({ ...head, supplierId: e.target.value })}>
              {suppliers.filter((s) => s.active).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></div>
          <div className="field"><label htmlFor={`${id}-in`}>{t('grnInvoiceNo', lang)}</label><input id={`${id}-in`} value={head.invoiceNo} maxLength={40} onChange={(e) => setHead({ ...head, invoiceNo: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-id`}>{t('grnInvoiceDate', lang)}</label><input id={`${id}-id`} type="date" value={head.invoiceDate} onChange={(e) => setHead({ ...head, invoiceDate: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-l`}>{t('grnInto', lang)}</label>
            <select id={`${id}-l`} value={locationId} onChange={(e) => setHead({ ...head, locationId: e.target.value })}>
              {locations.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
          <div className="field"><label htmlFor={`${id}-t`}>{t('grnInvoiceTotal', lang)}</label><input id={`${id}-t`} inputMode="decimal" value={head.total} onChange={(e) => setHead({ ...head, total: e.target.value })} /></div>
        </div>
        {lines.map((l, i) => (
          <GrnLineFields key={i} lang={lang} n={i + 1} line={l} item={itemsById[l.itemId]} amount={amounts[i]} onPick={(it) => pick(i, it)} onChange={(x) => setLine(i, x)}
            onRemove={lines.length > 1 ? () => setLines((ls) => ls.filter((_, n) => n !== i)) : undefined} />
        ))}
        <div className="actions">
          <button type="button" className="btn" onClick={() => setLines((ls) => [...ls, emptyLine()])}>{t('grnAddLine', lang)}</button>
          <span className="calc-result" role="status">{sum !== null ? fill(t('grnSum', lang), { total: rupeesText(sum) }) : ''}</span>
        </div>
        {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
        {msg?.grn && <div className="actions"><PrintLabels lang={lang} grn={msg.grn} /></div>}
        <div className="actions"><button type="submit" className="btn primary">{t('grnReceive', lang)}</button></div>
      </form>
    </section>
  );
}

function GrnLineFields({ lang, n, line, item, amount, onPick, onChange, onRemove }: {
  lang: Lang; n: number; line: LineDraft; item?: StockItem; amount: bigint | null; onPick: (it: StockItem) => void; onChange: (l: Partial<LineDraft>) => void; onRemove?: () => void;
}) {
  const [q, setQ] = useState('');
  const [found, setFound] = useState<StockItem[]>([]);
  const id = useId();
  useEffect(() => {
    if (q.trim().length < 2) { setFound([]); return; }
    const h = setTimeout(() => { searchStockItems({ q: q.trim(), limit: 10 }).then((r) => setFound(r.data as StockItem[])).catch(() => setFound([])); }, 250);
    return () => clearTimeout(h);
  }, [q]);
  const packs = item?.packs.filter((p) => p.active) ?? [];
  const f = (k: keyof LineDraft, label: string, extra: Record<string, unknown> = {}) => (
    <div className="field"><label htmlFor={`${id}-${k}`}>{label}</label><input id={`${id}-${k}`} value={line[k]} onChange={(e) => onChange({ [k]: e.target.value })} {...extra} /></div>
  );
  return (
    <fieldset className="calc">
      <legend>{fill(t('grnLine', lang), { n })}{item ? `: ${item.name}` : ''}</legend>
      {!item ? (
        <div className="stack">
          <div className="field"><label htmlFor={`${id}-q`}>{t('drugSearch', lang)}</label><input id={`${id}-q`} type="search" autoComplete="off" value={q} onChange={(e) => setQ(e.target.value)} /></div>
          {found.length > 0 && <ul className="results" aria-label={fill(t('grnLine', lang), { n })}>
            {found.map((it) => <li key={it.id}><span>{it.name}</span><button type="button" className="btn ghost" onClick={() => onPick(it)}>{t('grnChoose', lang)}</button></li>)}</ul>}
        </div>
      ) : (
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-p`}>{t('grnPack', lang)}</label>
            <select id={`${id}-p`} value={line.packId} onChange={(e) => onChange({ packId: e.target.value })}>
              {packs.map((p) => <option key={p.id} value={p.id}>{p.name} ({p.units})</option>)}</select></div>
          {f('qty', t('grnQty', lang), { inputMode: 'numeric' })}
          {f('free', t('grnFree', lang), { inputMode: 'numeric' })}
          {f('rate', t('grnRate', lang), { inputMode: 'decimal' })}
          {f('discount', t('grnDiscount', lang), { inputMode: 'decimal' })}
          {f('gst', t('stGst', lang), { inputMode: 'decimal' })}
          {f('batchNo', t('stBatchNo', lang), { maxLength: 30 })}
          {f('expiry', t('stExpiry', lang), { type: 'month' })}
          {f('mrp', t('stMrp', lang), { inputMode: 'decimal' })}
          <div className="field"><label htmlFor={`${id}-mp`}>{t('stMrpOn', lang)}</label>
            <select id={`${id}-mp`} value={line.mrpPackId} onChange={(e) => onChange({ mrpPackId: e.target.value })}>
              {packs.map((p) => <option key={p.id} value={p.id}>{p.name} ({p.units})</option>)}</select></div>
        </div>
      )}
      <div className="row-between">
        <span className="small">{amount !== null && item ? fill(t('grnLineAmount', lang), { amount: rupeesText(amount) }) : ''}</span>
        {onRemove && <button type="button" className="btn ghost" onClick={onRemove}>{fill(t('grnRemoveLine', lang), { n })}</button>}
      </div>
    </fieldset>
  );
}

function PrintLabels({ lang, grn }: { lang: Lang; grn: Grn }) {
  const [error, setError] = useState<string | null>(null);
  const open = async () => {
    setError(null);
    try {
      const blob = await apiBlob(`/api/grns/${grn.id}/labels`);
      const url = URL.createObjectURL(new Blob([blob], { type: 'text/html' }));
      const w = window.open(url, '_blank');
      if (w) w.addEventListener('load', () => w.print(), { once: true });
      setTimeout(() => URL.revokeObjectURL(url), 60_000);
    } catch (x) { setError(purchaseProblem(x, lang)); }
  };
  return (
    <>
      <button type="button" className="btn" aria-label={`${fill(t('grnPrintLabels', lang), { n: grn.labelCount })}: ${grn.number}`} onClick={() => void open()}>
        {fill(t('grnPrintLabels', lang), { n: grn.labelCount })}</button>
      {error && <span role="alert" className="notice">{error}</span>}
    </>
  );
}

function Receipts({ lang, list }: { lang: Lang; list: Grn[] | null }) {
  const id = useId();
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('grnRecent', lang)}</h2>
      {list === null ? null : list.length === 0 ? <p className="muted">{t('grnNone', lang)}</p> : (
        <ul className="results" aria-labelledby={`${id}-h`}>
          {list.map((g) => (
            <li key={g.id}>
              <span><strong>{g.number}</strong> · {g.supplierName} · {fill(t('grnInvoiceLine', lang), { no: g.invoiceNo, date: g.invoiceDate, total: g.total })}<br />
                <span className="muted small">{g.lines.map((l) => `${l.itemName} ${l.batchNo}: ${l.qtyPacks}${l.freePacks ? ` + ${l.freePacks}` : ''} ${l.packName}`).join(' · ')}</span></span>
              <PrintLabels lang={lang} grn={g} />
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function Suppliers({ lang, list, onChange }: { lang: Lang; list: Supplier[]; onChange: () => void }) {
  const [f, setF] = useState({ name: '', gstin: '', phone: '' });
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    const gstin = f.gstin.trim().toUpperCase(), phone = f.phone.trim();
    if (!f.name.trim() || (gstin && !/^\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/.test(gstin)) || (phone && !/^\d{10}$/.test(phone))) { setError(t('errSupplierInput', lang)); return; }
    try { await addSupplier({ name: f.name.trim(), gstin: gstin || undefined, phone: phone || undefined }); setF({ name: '', gstin: '', phone: '' }); onChange(); }
    catch (x) { setError(purchaseProblem(x, lang)); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('supTitle', lang)}</h2>
      <ul className="results" aria-labelledby={`${id}-h`}>
        {list.map((s) => <li key={s.id}><span><strong>{s.name}</strong> <span className="muted small">{[s.gstin, s.phone].filter(Boolean).join(' · ')}</span></span></li>)}
      </ul>
      <form className="stack" noValidate onSubmit={(e) => void submit(e)} aria-label={t('supAdd', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-n`}>{t('stName', lang)}</label><input id={`${id}-n`} value={f.name} maxLength={120} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-g`}>GSTIN</label><input id={`${id}-g`} value={f.gstin} maxLength={15} onChange={(e) => setF({ ...f, gstin: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-p`}>{t('supPhone', lang)}</label><input id={`${id}-p`} inputMode="tel" value={f.phone} maxLength={10} onChange={(e) => setF({ ...f, phone: e.target.value })} /></div>
        </div>
        {error && <p role="alert" className="notice">{error}</p>}
        <div className="actions"><button type="submit" className="btn">{t('supAdd', lang)}</button></div>
      </form>
    </section>
  );
}
