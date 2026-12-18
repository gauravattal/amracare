// DEV-034 Pharmacy & store (DISPENSE, STOCK_ADJUST, DRUG_MANAGE), handbook 9q: the item master. Find stock items;
// each shows its base unit, packs and batches (expiry, MRP per pack, price of one unit) and a quantity calculator
// (so many strips, boxes or loose units = base units = the fewest packs, priced from a batch). DRUG_MANAGE also makes
// items for all medicines, adds other items and packs, and keeps the branch's stock locations; batches can also be
// added with STOCK_ADJUST. Dispensing and stock come in DEV-036 and DEV-037.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  addStockBatch, addStockItem, addStockItemsFromMedicines, addStockLocation, addStockPack, convertStockQuantity, listStockLocations,
  searchStockItems, updateStockLocation,
  type Conversion, type FromMedicinesResult, type Location, type StockItem,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { BASE_UNITS, baseUnitText, conversionText, mrpOk, packsText, stockProblem, type BaseUnit } from './stock';

export function Pharmacy({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canManage = permissions.includes('DRUG_MANAGE');
  const canBatch = canManage || permissions.includes('STOCK_ADJUST');
  return (
    <>
      <Items lang={lang} canManage={canManage} canBatch={canBatch} />
      {canManage && <Locations lang={lang} />}
    </>
  );
}

function Items({ lang, canManage, canBatch }: { lang: Lang; canManage: boolean; canBatch: boolean }) {
  const [q, setQ] = useState('');
  const [list, setList] = useState<StockItem[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => {
    searchStockItems({ q: q.trim(), includeInactive: canManage, limit: 100 }).then((r) => setList(r.data as StockItem[])).catch((e) => { setList([]); setError(stockProblem(e, lang)); });
  }, [q, canManage, lang]);
  useEffect(() => { const h = setTimeout(load, 250); return () => clearTimeout(h); }, [load]);
  const fromMedicines = async () => {
    setError(null);
    try {
      const r = (await addStockItemsFromMedicines()).data as FromMedicinesResult;
      setNote(fill(t('stFromMedicinesDone', lang), { added: r.added, there: r.alreadyThere })); load();
    } catch (e) { setError(stockProblem(e, lang)); }
  };
  const replace = (it: StockItem) => setList((l) => (l ?? []).map((x) => (x.id === it.id ? it : x)));
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('stItems', lang)}</h2>
      {note && <p role="status" className="success">{note}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {canManage && (
        <>
          <p className="muted small">{t('stGstNote', lang)}</p>
          <div className="actions">
            <button type="button" className="btn" onClick={() => void fromMedicines()}>{t('stFromMedicines', lang)}</button>
            <button type="button" className="btn" onClick={() => setAdding(!adding)}>{t('stAddItem', lang)}</button>
          </div>
          {adding && <NewItem lang={lang} onDone={(it) => { setAdding(false); if (it) { setQ(it.name); setOpen(it.id); } }} />}
        </>
      )}
      <div className="field"><label htmlFor={`${id}-q`}>{t('drugSearch', lang)}</label>
        <input id={`${id}-q`} type="search" value={q} autoComplete="off" onChange={(e) => setQ(e.target.value)} /></div>
      {list === null ? <p role="status" className="muted">{t('loading', lang)}</p> : list.length === 0 ? <p className="muted">{t('drugNone', lang)}</p> : (
        <ul className="results" aria-label={t('stItems', lang)}>
          {list.map((it) => (
            <li key={it.id} className="stack">
              <div className="row-between">
                <span><strong>{it.name}</strong>{!it.active && <span className="pill warn">{t('drugOff', lang)}</span>}
                  {it.schedule !== 'NONE' && <span className="pill">{`Sch. ${it.schedule}`}</span>}<br />
                  <span className="muted small">{packsText(it, lang)} · {it.batches.length} {t('stBatches', lang).toLowerCase()}</span></span>
                <button type="button" className="btn ghost" aria-expanded={open === it.id} aria-label={`${t(open === it.id ? 'nClose' : 'nOpen', lang)}: ${it.name}`}
                  onClick={() => setOpen(open === it.id ? null : it.id)}>{t(open === it.id ? 'nClose' : 'nOpen', lang)}</button>
              </div>
              {open === it.id && <ItemDetail lang={lang} item={it} canManage={canManage} canBatch={canBatch} onChange={replace} />}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function ItemDetail({ lang, item, canManage, canBatch, onChange }: {
  lang: Lang; item: StockItem; canManage: boolean; canBatch: boolean; onChange: (it: StockItem) => void;
}) {
  const [error, setError] = useState<string | null>(null);
  const [pack, setPack] = useState({ name: '', units: '', barcode: '' });
  const [batch, setBatch] = useState({ batchNo: '', expiry: '', mrp: '', mrpPackId: item.packs.find((p) => p.active)?.id ?? '', manufacturer: '' });
  const id = useId();
  const unit = item.baseUnit as BaseUnit;
  const run = async (f: () => Promise<{ data: unknown }>) => {
    setError(null);
    try { onChange((await f()).data as StockItem); return true; } catch (e) { setError(stockProblem(e, lang)); return false; }
  };
  const addPack = async (e: FormEvent) => {
    e.preventDefault();
    const n = Number(pack.units);
    if (!pack.name.trim() || !Number.isInteger(n) || n < 1) { setError(t('errRxInput', lang)); return; }
    if (await run(() => addStockPack(item.id, { name: pack.name.trim(), units: n, barcode: pack.barcode.trim() || undefined }))) setPack({ name: '', units: '', barcode: '' });
  };
  const addBatch = async (e: FormEvent) => {
    e.preventDefault();
    if (!mrpOk(batch.mrp)) { setError(t('errMrp', lang)); return; }
    if (!batch.batchNo.trim() || !/^\d{4}-\d{2}$/.test(batch.expiry)) { setError(t('errRxInput', lang)); return; }
    if (await run(() => addStockBatch(item.id, { batchNo: batch.batchNo.trim(), expiry: batch.expiry, mrp: batch.mrp.trim(), mrpPackId: batch.mrpPackId,
      manufacturer: batch.manufacturer.trim() || undefined }))) setBatch({ ...batch, batchNo: '', expiry: '', mrp: '', manufacturer: '' });
  };
  return (
    <div className="stock-detail stack">
      <p className="small">{t('stBaseUnit', lang)}: <strong>{baseUnitText(unit, lang)}</strong> · {item.allowLoose ? t('stAllowLoose', lang) : t('stNotWhole', lang)}
        {' · '}{t('stGst', lang)} {item.gstRate}{item.hsnCode ? ` · HSN ${item.hsnCode}` : ''}</p>
      {error && <p role="alert" className="notice">{error}</p>}
      <h3 className="plain">{t('stBatches', lang)}</h3>
      {item.batches.length === 0 ? <p className="muted small">{t('stNoBatches', lang)}</p> : (
        <ul className="note-versions">
          {item.batches.map((b) => (
            <li key={b.id}>{fill(t('stBatchLine', lang), { batch: b.batchNo, month: b.expiryMonth, mrp: b.mrp, pack: b.mrpPackName, unit: b.unitPrice })}
              {b.expired && <span className="flag critical">{t('stExpired', lang)}</span>}</li>
          ))}
        </ul>
      )}
      <Calculator lang={lang} item={item} />
      {canBatch && (
        <form className="stack" noValidate onSubmit={(e) => void addBatch(e)} aria-label={`${t('stAddBatch', lang)}: ${item.name}`}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-bn`}>{t('stBatchNo', lang)}</label><input id={`${id}-bn`} value={batch.batchNo} maxLength={30} onChange={(e) => setBatch({ ...batch, batchNo: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-ex`}>{t('stExpiry', lang)}</label><input id={`${id}-ex`} type="month" value={batch.expiry} onChange={(e) => setBatch({ ...batch, expiry: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-mrp`}>{t('stMrp', lang)}</label><input id={`${id}-mrp`} inputMode="decimal" value={batch.mrp} onChange={(e) => setBatch({ ...batch, mrp: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-on`}>{t('stMrpOn', lang)}</label>
              <select id={`${id}-on`} value={batch.mrpPackId} onChange={(e) => setBatch({ ...batch, mrpPackId: e.target.value })}>
                {item.packs.filter((p) => p.active).map((p) => <option key={p.id} value={p.id}>{p.name} ({p.units})</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-mf`}>{t('stManufacturer', lang)}</label><input id={`${id}-mf`} value={batch.manufacturer} maxLength={80} onChange={(e) => setBatch({ ...batch, manufacturer: e.target.value })} /></div>
          </div>
          <div className="actions"><button type="submit" className="btn">{t('stAddBatch', lang)}</button></div>
        </form>
      )}
      {canManage && (
        <form className="stack" noValidate onSubmit={(e) => void addPack(e)} aria-label={`${t('stAddPack', lang)}: ${item.name}`}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-pn`}>{t('stPackName', lang)}</label><input id={`${id}-pn`} value={pack.name} maxLength={40} onChange={(e) => setPack({ ...pack, name: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-pu`}>{t('stPackUnits', lang)}</label><input id={`${id}-pu`} inputMode="numeric" value={pack.units} onChange={(e) => setPack({ ...pack, units: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-pb`}>{t('stBarcode', lang)}</label><input id={`${id}-pb`} value={pack.barcode} maxLength={40} onChange={(e) => setPack({ ...pack, barcode: e.target.value })} /></div>
          </div>
          <div className="actions"><button type="submit" className="btn">{t('stAddPack', lang)}</button></div>
        </form>
      )}
    </div>
  );
}

/** DEV-034 done-when on the screen: so many of a pack, or base units, converted and priced by the server. */
function Calculator({ lang, item }: { lang: Lang; item: StockItem }) {
  const [qty, setQty] = useState('1');
  const [packId, setPackId] = useState(item.packs.find((p) => p.active && p.units > 1)?.id ?? '');
  const [batchId, setBatchId] = useState(item.batches.find((b) => !b.expired)?.id ?? '');
  const [result, setResult] = useState<Conversion | null>(null);
  const id = useId();
  useEffect(() => {
    const n = Number(qty);
    if (!Number.isInteger(n) || n < 0) { setResult(null); return; }
    const h = setTimeout(() => {
      convertStockQuantity(item.id, { qty: n, packId: packId || undefined, batchId: batchId || undefined })
        .then((r) => setResult(r.data as Conversion)).catch(() => setResult(null));
    }, 200);
    return () => clearTimeout(h);
  }, [qty, packId, batchId, item.id]);
  const unit = item.baseUnit as BaseUnit;
  return (
    <fieldset className="calc">
      <legend>{t('stConvert', lang)}</legend>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-q`}>{t('stQty', lang)}</label><input id={`${id}-q`} inputMode="numeric" value={qty} onChange={(e) => setQty(e.target.value)} /></div>
        <div className="field"><label htmlFor={`${id}-p`}>{t('stOf', lang)}</label>
          <select id={`${id}-p`} value={packId} onChange={(e) => setPackId(e.target.value)}>
            <option value="">{baseUnitText(unit, lang)}</option>
            {item.packs.filter((p) => p.active).map((p) => <option key={p.id} value={p.id}>{p.name} ({p.units})</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-b`}>{t('stPriceWith', lang)}</label>
          <select id={`${id}-b`} value={batchId} onChange={(e) => setBatchId(e.target.value)}>
            <option value="">{t('stNoBatch', lang)}</option>
            {item.batches.map((b) => <option key={b.id} value={b.id}>{b.batchNo} · {b.expiryMonth}</option>)}</select></div>
      </div>
      <p role="status" className="calc-result">{result ? conversionText(result, unit, lang) : ''}</p>
      {result && !result.whole && <p className="notice">{t('stNotWhole', lang)}</p>}
    </fieldset>
  );
}

function NewItem({ lang, onDone }: { lang: Lang; onDone: (it: StockItem | null) => void }) {
  const [f, setF] = useState({ name: '', kind: 'CONSUMABLE' as 'CONSUMABLE' | 'OTHER', baseUnit: 'PIECE' as BaseUnit, allowLoose: true, gst: '18', hsn: '',
    pack: 'Piece', units: '1' });
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const units = Number(f.units), gst = Number(f.gst);
    if (!f.name.trim() || !f.pack.trim() || !Number.isInteger(units) || units < 1 || !Number.isFinite(gst) || gst < 0 || gst > 40) { setError(t('errRxInput', lang)); return; }
    try {
      const r = await addStockItem({ name: f.name.trim(), kind: f.kind, baseUnit: f.baseUnit, allowLoose: f.allowLoose, gstRate: gst,
        hsnCode: f.hsn.trim() || undefined, packs: [{ name: f.pack.trim(), units }] });
      onDone(r.data as StockItem);
    } catch (x) { setError(stockProblem(x, lang)); }
  };
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void submit(e)} aria-label={t('stAddItem', lang)}>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-n`}>{t('stName', lang)}</label><input id={`${id}-n`} value={f.name} maxLength={160} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-k`}>{t('stKind', lang)}</label>
          <select id={`${id}-k`} value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as 'CONSUMABLE' | 'OTHER' })}>
            {(['CONSUMABLE', 'OTHER'] as const).map((k) => <option key={k} value={k}>{t(`stKind${k}` as Key, lang)}</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-u`}>{t('stBaseUnit', lang)}</label>
          <select id={`${id}-u`} value={f.baseUnit} onChange={(e) => setF({ ...f, baseUnit: e.target.value as BaseUnit })}>
            {BASE_UNITS.map((u) => <option key={u} value={u}>{baseUnitText(u, lang)}</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-g`}>{t('stGst', lang)}</label><input id={`${id}-g`} inputMode="decimal" value={f.gst} onChange={(e) => setF({ ...f, gst: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-h`}>{t('stHsn', lang)}</label><input id={`${id}-h`} inputMode="numeric" value={f.hsn} maxLength={8} onChange={(e) => setF({ ...f, hsn: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-pn`}>{t('stPackName', lang)}</label><input id={`${id}-pn`} value={f.pack} maxLength={40} onChange={(e) => setF({ ...f, pack: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-pu`}>{t('stPackUnits', lang)}</label><input id={`${id}-pu`} inputMode="numeric" value={f.units} onChange={(e) => setF({ ...f, units: e.target.value })} /></div>
      </div>
      <label className="choice"><input type="checkbox" checked={f.allowLoose} onChange={(e) => setF({ ...f, allowLoose: e.target.checked })} /> {t('stAllowLoose', lang)}</label>
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button type="submit" className="btn primary">{t('save', lang)}</button>
        <button type="button" className="btn ghost" onClick={() => onDone(null)}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

function Locations({ lang }: { lang: Lang }) {
  const [list, setList] = useState<Location[] | null>(null);
  const [name, setName] = useState('');
  const [kind, setKind] = useState<Location['kind']>('STORE');
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => { listStockLocations({ includeInactive: true }).then((r) => setList(r.data as Location[])).catch(() => setList([])); }, []);
  useEffect(load, [load]);
  const run = async (f: () => Promise<unknown>) => { setError(null); try { await f(); load(); return true; } catch (e) { setError(stockProblem(e, lang)); return false; } };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('stLocations', lang)}</h2>
      {error && <p role="alert" className="notice">{error}</p>}
      <ul className="results" aria-labelledby={`${id}-h`}>
        {(list ?? []).map((l) => (
          <li key={l.id}>
            <span><strong>{l.name}</strong> <span className="muted small">· {t(`stLoc${l.kind}` as Key, lang)}</span>{!l.active && <span className="pill warn">{t('drugOff', lang)}</span>}</span>
            <button type="button" className="btn ghost" aria-label={`${t(l.active ? 'labTestOff' : 'labTestOn', lang)}: ${l.name}`}
              onClick={() => void run(() => updateStockLocation(l.id, { name: l.name, kind: l.kind, active: !l.active, version: l.version }))}>{t(l.active ? 'labTestOff' : 'labTestOn', lang)}</button>
          </li>
        ))}
      </ul>
      <form className="actions" noValidate aria-label={t('stAddLocation', lang)} onSubmit={(e) => { e.preventDefault(); if (name.trim()) void run(() => addStockLocation({ name: name.trim(), kind })).then((ok) => { if (ok) setName(''); }); }}>
        <div className="field inline"><label htmlFor={`${id}-n`}>{t('stLocName', lang)}</label><input id={`${id}-n`} value={name} maxLength={60} onChange={(e) => setName(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-k`}>{t('stKind', lang)}</label>
          <select id={`${id}-k`} value={kind} onChange={(e) => setKind(e.target.value as Location['kind'])}>
            {(['STORE', 'DISPENSARY', 'WARD'] as const).map((k) => <option key={k} value={k}>{t(`stLoc${k}` as Key, lang)}</option>)}</select></div>
        <button type="submit" className="btn">{t('stAddLocation', lang)}</button>
      </form>
    </section>
  );
}
