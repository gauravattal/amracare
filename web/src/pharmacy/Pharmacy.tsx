// DEV-034 Pharmacy & store (DISPENSE, STOCK_ADJUST, DRUG_MANAGE), handbook 9q: the item master. Find stock items;
// each shows its base unit, packs and batches (expiry, MRP per pack, price of one unit) and a quantity calculator
// (so many strips, boxes or loose units = base units = the fewest packs, priced from a batch). DRUG_MANAGE also makes
// items for all medicines, adds other items and packs, and keeps the branch's stock locations; batches can also be
// added with STOCK_ADJUST. DEV-036 (handbook 9r): "Stock here" shows the balances at one location (packs + loose units,
// soonest expiry first) and lets STOCK_ADJUST correct a count or move a batch, DISPENSE or STOCK_ADJUST take stock out;
// opening stock is added per batch in the item; emergency issues waiting for stock are listed. Dispensing is DEV-037.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  addStockBatch, addStockItem, addStockItemsFromMedicines, addStockLocation, addStockPack, adjustStock, convertStockQuantity, issueStock,
  decideWriteOff, listPendingIssues, listStockBalances, listStockLocations, listWriteOffs, quarantineExpired, recallBatch, receiveStock, requestWriteOff,
  searchStockItems, transferStock, updateStockLocation, type QuarantineResult, type WriteOff,
  type Balance, type Conversion, type FromMedicinesResult, type Location, type Pending, type StockItem, type StockResult,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { RefillsToPrepare } from '../refill/Refills';
import { Dispense } from './Dispense';
import { dispenseProblem } from './dispense';
import { Purchases } from './Purchases';
import { PharmacySettings, ReturnsDesk, StockCounts } from './Returns';
import { IndentsPanel, ParLevelsPanel } from './Indents';
import { ReorderLevelForm, ReorderList, StockAlerts } from './Reorder';
import { BASE_UNITS, balanceText, baseUnitText, changeError, conversionText, mrpOk, packsText, stockProblem, type BaseUnit, type StockAction } from './stock';

export function Pharmacy({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const canManage = permissions.includes('DRUG_MANAGE');
  const canAdjust = permissions.includes('STOCK_ADJUST');
  const canBatch = canManage || canAdjust;
  const canIssue = canAdjust || permissions.includes('DISPENSE');
  const canDispense = permissions.includes('DISPENSE');
  const canApprove = permissions.includes('STOCK_APPROVE');
  const [stamp, setStamp] = useState(0);
  return (
    <>
      <StockAlerts lang={lang} stamp={stamp} />
      {canDispense && <Dispense lang={lang} onStock={() => setStamp((n) => n + 1)} />}
      {canDispense && <RefillsToPrepare lang={lang} />}
      <Items lang={lang} canManage={canManage} canBatch={canBatch} canReceive={canAdjust} onStock={() => setStamp((n) => n + 1)} />
      <StockHere lang={lang} canAdjust={canAdjust} canIssue={canIssue} stamp={stamp} onChanged={() => setStamp((n) => n + 1)} />
      {canAdjust && <Purchases lang={lang} onStock={() => setStamp((n) => n + 1)} />}
      {canAdjust && <ReorderList lang={lang} stamp={stamp} />}
      {(canAdjust || canManage) && <IndentsPanel lang={lang} canIssue={canAdjust} canRequest={canAdjust} stamp={stamp} onStock={() => setStamp((n) => n + 1)} />}
      {(canAdjust || canManage) && <ParLevelsPanel lang={lang} stamp={stamp} />}
      <PendingIssues lang={lang} stamp={stamp} />
      {(canAdjust || canApprove) && <WriteOffs lang={lang} canApprove={canApprove} stamp={stamp} onStock={() => setStamp((n) => n + 1)} />}
      {canDispense && <ReturnsDesk lang={lang} onStock={() => setStamp((n) => n + 1)} />}
      {(canAdjust || canApprove) && <StockCounts lang={lang} canCount={canAdjust} canApprove={canApprove} onStock={() => setStamp((n) => n + 1)} />}
      {permissions.includes('SETTINGS_MANAGE') && <PharmacySettings lang={lang} />}
      {canManage && <Locations lang={lang} />}
    </>
  );
}

function Items({ lang, canManage, canBatch, canReceive, onStock }: { lang: Lang; canManage: boolean; canBatch: boolean; canReceive: boolean; onStock: () => void }) {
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
              {open === it.id && <ItemDetail lang={lang} item={it} canManage={canManage} canBatch={canBatch} canRecall={canReceive} onChange={replace} onStock={onStock} />}
              {open === it.id && canReceive && it.batches.some((b) => !b.expired) && <AddStock lang={lang} item={it} onDone={onStock} />}
              {open === it.id && canReceive && <ReorderLevelForm lang={lang} item={it} onSaved={onStock} />}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function ItemDetail({ lang, item, canManage, canBatch, canRecall, onChange, onStock }: {
  lang: Lang; item: StockItem; canManage: boolean; canBatch: boolean; canRecall: boolean; onChange: (it: StockItem) => void; onStock: () => void;
}) {
  const [recalling, setRecalling] = useState<string | null>(null);
  const [recallReason, setRecallReason] = useState('');
  const [recallNote, setRecallNote] = useState<string | null>(null);
  const recall = async (batchId: string) => {
    if (!recallReason.trim()) { setError(t('errReasonNeeded', lang)); return; }
    setError(null);
    try {
      const r = (await recallBatch(batchId, { reason: recallReason.trim() })).data as QuarantineResult;
      setRecallNote(fill(t('stRecalled', lang), { n: r.units })); setRecalling(null); setRecallReason(''); onStock();
    } catch (x) { setError(dispenseProblem(x, lang)); }
  };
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
              {b.expired && <span className="flag critical">{t('stExpired', lang)}</span>}
              {canRecall && recalling !== b.id && <button type="button" className="btn ghost" aria-label={`${t('stRecall', lang)}: ${b.batchNo}`} onClick={() => { setRecalling(b.id); setRecallNote(null); }}>{t('stRecall', lang)}</button>}
              {recalling === b.id && (
                <span className="actions">
                  <span className="field inline"><label htmlFor={`${id}-rr`}>{t('stRecallReason', lang)}</label>
                    <input id={`${id}-rr`} value={recallReason} maxLength={300} onChange={(e) => setRecallReason(e.target.value)} /></span>
                  <button type="button" className="btn" onClick={() => void recall(b.id)}>{fill(t('stRecallConfirm', lang), { batch: b.batchNo })}</button>
                  <button type="button" className="btn ghost" onClick={() => setRecalling(null)}>{t('cancel', lang)}</button>
                </span>
              )}</li>
          ))}
        </ul>
      )}
      {recallNote && <p role="status" className="success">{recallNote}</p>}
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

/** Locations of the working branch that are switched on, once per screen. */
function useLocations(): Location[] {
  const [list, setList] = useState<Location[]>([]);
  useEffect(() => { listStockLocations({}).then((r) => setList((r.data as Location[]).filter((l) => l.active))).catch(() => setList([])); }, []);
  return list;
}

/** DEV-036 opening stock for one of the item's batches (STOCK_ADJUST). Purchases add stock through GRN (DEV-035). */
function AddStock({ lang, item, onDone }: { lang: Lang; item: StockItem; onDone: () => void }) {
  const locations = useLocations();
  const batches = item.batches.filter((b) => !b.expired);
  const [f, setF] = useState({ locationId: '', batchId: batches[0]?.id ?? '', qty: '', cost: '' });
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  const unit = item.baseUnit as BaseUnit;
  const loc = f.locationId || locations[0]?.id || '';
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const n = Number(f.qty);
    if (!loc || !Number.isInteger(n) || n < 1 || (f.cost.trim() && !/^\d{1,8}(\.\d{1,4})?$/.test(f.cost.trim()))) { setMsg({ ok: false, text: t('errRxInput', lang) }); return; }
    try {
      const r = (await receiveStock({ locationId: loc, batchId: f.batchId, qty: n, unitCost: f.cost.trim() || undefined, reason: t('stOpening', lang) })).data as StockResult;
      const after = r.movements[r.movements.length - 1]?.balanceAfter ?? n;
      setMsg({ ok: true, text: fill(t('stChanged', lang), { n: after, unit: baseUnitText(unit, lang) }) });
      setF({ ...f, qty: '', cost: '' }); onDone();
    } catch (x) { setMsg({ ok: false, text: stockProblem(x, lang) }); }
  };
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void submit(e)} aria-label={`${t('stAddStock', lang)}: ${item.name}`}>
      <h3 className="plain">{t('stAddStock', lang)}</h3>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-l`}>{t('stLocation', lang)}</label>
          <select id={`${id}-l`} value={loc} onChange={(e) => setF({ ...f, locationId: e.target.value })}>
            {locations.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-b`}>{t('stBatch', lang)}</label>
          <select id={`${id}-b`} value={f.batchId} onChange={(e) => setF({ ...f, batchId: e.target.value })}>
            {batches.map((b) => <option key={b.id} value={b.id}>{b.batchNo} · {b.expiryMonth}</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-q`}>{fill(t('stUnits', lang), { unit: baseUnitText(unit, lang) })}</label>
          <input id={`${id}-q`} inputMode="numeric" value={f.qty} onChange={(e) => setF({ ...f, qty: e.target.value })} /></div>
        <div className="field"><label htmlFor={`${id}-c`}>{t('stUnitCost', lang)}</label>
          <input id={`${id}-c`} inputMode="decimal" value={f.cost} onChange={(e) => setF({ ...f, cost: e.target.value })} /></div>
      </div>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <div className="actions"><button type="submit" className="btn">{t('stAddStock', lang)}</button></div>
    </form>
  );
}

/** DEV-036 balances at one location; a row opens a change: take out, correct the count, or move. */
function StockHere({ lang, canAdjust, canIssue, stamp, onChanged }: { lang: Lang; canAdjust: boolean; canIssue: boolean; stamp: number; onChanged: () => void }) {
  const locations = useLocations();
  const [locationId, setLocationId] = useState('');
  const [list, setList] = useState<Balance[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const id = useId();
  const loc = locationId || locations[0]?.id || '';
  const load = useCallback(() => {
    if (!loc) return;
    listStockBalances({ locationId: loc }).then((r) => setList(r.data as Balance[])).catch(() => setList([]));
  }, [loc]);
  useEffect(load, [load, stamp]);
  const actions: StockAction[] = [...(canIssue ? ['issue' as const] : []), ...(canAdjust ? ['adjust' as const, 'transfer' as const, 'writeoff' as const] : [])];
  const quarantine = async () => {
    try {
      const r = (await quarantineExpired()).data as QuarantineResult;
      setNote(fill(t('stQuarantined', lang), { n: r.units, b: r.batches })); load();
    } catch (x) { setNote(dispenseProblem(x, lang)); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('stStock', lang)}</h2>
      <div className="field inline"><label htmlFor={`${id}-l`}>{t('stLocation', lang)}</label>
        <select id={`${id}-l`} value={loc} onChange={(e) => { setLocationId(e.target.value); setOpen(null); setNote(null); }}>
          {locations.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
      {canAdjust && <div className="actions"><button type="button" className="btn" onClick={() => void quarantine()}>{t('stQuarantineExpired', lang)}</button></div>}
      {note && <p role="status" className="success">{note}</p>}
      {list === null ? <p role="status" className="muted">{t('loading', lang)}</p> : list.length === 0 ? <p className="muted">{t('stNoStock', lang)}</p> : (
        <ul className="results" aria-label={t('stStock', lang)}>
          {list.map((b) => {
            const key = `${b.batchId}`;
            const blocked = b.expired || b.recalled || b.quarantine;
            const rowActions = blocked ? actions.filter((a) => a === 'writeoff') : actions;
            return (
              <li key={key} className="stack">
                <div className="row-between">
                  <span><strong>{b.itemName}</strong> <span className="muted small">· {b.batchNo} · {b.expiryDate.slice(0, 7)}</span>
                    {b.expired && <span className="flag critical">{t('stExpired', lang)}</span>}
                    {b.recalled && <span className="flag critical">{t('stRecalledFlag', lang)}</span>}
                    {b.quarantine && <span className="pill warn">{t('stLocQUARANTINE', lang)}</span>}<br />
                    <span className="stock-qty">{balanceText(b, lang)}</span> <span className="muted small">({b.qty} {baseUnitText(b.baseUnit, lang)})</span></span>
                  {rowActions.length > 0 && (
                    <button type="button" className="btn ghost" aria-expanded={open === key} aria-label={`${t('stChange', lang)}: ${b.itemName} ${b.batchNo}`}
                      onClick={() => setOpen(open === key ? null : key)}>{t(open === key ? 'nClose' : 'stChange', lang)}</button>
                  )}
                </div>
                {open === key && <StockChange lang={lang} balance={b} actions={rowActions} locations={locations}
                  onDone={(text) => { setOpen(null); setNote(text); onChanged(); }} />}
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}

const ACTION_WORD: Record<StockAction, Key> = { issue: 'stTakeOut', adjust: 'stCorrect', transfer: 'stMove', writeoff: 'stWriteOff' };

function StockChange({ lang, balance, actions, locations, onDone }: {
  lang: Lang; balance: Balance; actions: StockAction[]; locations: Location[]; onDone: (note: string) => void;
}) {
  const [a, setA] = useState<StockAction>(actions[0]);
  const [qty, setQty] = useState('');
  const [reason, setReason] = useState('');
  const [to, setTo] = useState(locations.find((l) => l.id !== balance.locationId)?.id ?? '');
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const unit = baseUnitText(balance.baseUnit, lang);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const bad = changeError(a, qty, reason, to, balance.locationId);
    if (bad) { setError(t(bad, lang)); return; }
    const n = Number(qty.trim()), why = reason.trim() || undefined;
    if (a === 'writeoff') {
      try { await requestWriteOff({ locationId: balance.locationId, batchId: balance.batchId, qty: n, reason: why ?? '' }); onDone(t('stWriteOffAsked', lang)); }
      catch (x) { setError(dispenseProblem(x, lang)); }
      return;
    }
    try {
      const r = (a === 'issue' ? await issueStock({ locationId: balance.locationId, itemId: balance.itemId, batchId: balance.batchId, qty: n, reason: why })
        : a === 'adjust' ? await adjustStock({ locationId: balance.locationId, batchId: balance.batchId, delta: n, reason: why ?? '' })
        : await transferStock({ fromLocationId: balance.locationId, toLocationId: to, batchId: balance.batchId, qty: n, reason: why })).data as StockResult;
      const here = r.movements.find((m) => m.locationId === balance.locationId);
      onDone(fill(t('stChanged', lang), { n: here?.balanceAfter ?? 0, unit }));
    } catch (x) { setError(stockProblem(x, lang)); }
  };
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void submit(e)} aria-label={`${t('stChange', lang)}: ${balance.itemName} ${balance.batchNo}`}>
      <fieldset className="choices"><legend className="sr-only">{t('stChange', lang)}</legend>
        {actions.map((x) => <label key={x} className="choice"><input type="radio" name={`${id}-a`} checked={a === x} onChange={() => { setA(x); setError(null); }} /> {t(ACTION_WORD[x], lang)}</label>)}
      </fieldset>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-q`}>{fill(t('stUnits', lang), { unit })}</label>
          <input id={`${id}-q`} inputMode={a === 'adjust' ? 'text' : 'numeric'} value={qty} onChange={(e) => setQty(e.target.value)}
            aria-describedby={a === 'adjust' ? `${id}-hint` : undefined} /></div>
        {a === 'transfer' && (
          <div className="field"><label htmlFor={`${id}-to`}>{t('stMoveTo', lang)}</label>
            <select id={`${id}-to`} value={to} onChange={(e) => setTo(e.target.value)}>
              {locations.filter((l) => l.id !== balance.locationId).map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
        )}
        <div className="field"><label htmlFor={`${id}-r`}>{t('reason', lang)}</label>
          <input id={`${id}-r`} value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></div>
      </div>
      {a === 'adjust' && <p id={`${id}-hint`} className="muted small">{t('stDeltaHint', lang)}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions"><button type="submit" className="btn primary">{t('stDoChange', lang)}</button></div>
    </form>
  );
}

/** EC-30: emergency ward issues still waiting for stock at this branch. */
function PendingIssues({ lang, stamp }: { lang: Lang; stamp: number }) {
  const [list, setList] = useState<Pending[] | null>(null);
  const id = useId();
  useEffect(() => { listPendingIssues({}).then((r) => setList(r.data as Pending[])).catch(() => setList([])); }, [stamp]);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('stPending', lang)}</h2>
      <p className="muted small">{t('stPendingNote', lang)}</p>
      {list === null ? null : list.length === 0 ? <p className="muted">{t('stNoPending', lang)}</p> : (
        <ul className="note-versions" aria-labelledby={`${id}-h`}>
          {list.map((p) => <li key={p.id}><span className="flag">{fill(t('stPendingLine', lang), { item: p.itemName, qty: p.qty, loc: p.locationName, reason: p.reason, who: p.flaggedName })}</span></li>)}
        </ul>
      )}
    </section>
  );
}

/** EC-24: write-offs wait for someone with STOCK_APPROVE (not the person who asked). */
function WriteOffs({ lang, canApprove, stamp, onStock }: { lang: Lang; canApprove: boolean; stamp: number; onStock: () => void }) {
  const [list, setList] = useState<WriteOff[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => { listWriteOffs({}).then((r) => setList(r.data as WriteOff[])).catch(() => setList([])); }, []);
  useEffect(load, [load, stamp]);
  const decide = async (w: WriteOff, approve: boolean) => {
    setError(null);
    try { await decideWriteOff(w.id, { approve }); load(); if (approve) onStock(); } catch (x) { setError(dispenseProblem(x, lang)); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('stWriteOffs', lang)}</h2>
      {error && <p role="alert" className="notice">{error}</p>}
      {list === null ? null : list.length === 0 ? <p className="muted">{t('stNoWriteOffs', lang)}</p> : (
        <ul className="results" aria-labelledby={`${id}-h`}>
          {list.map((w) => (
            <li key={w.id}>
              <span>{fill(t('stWriteOffLine', lang), { item: w.itemName, batch: w.batchNo, qty: w.qty, loc: w.locationName, reason: w.reason, who: w.requestedName })}
                {' '}<span className={w.status === 'PENDING' ? 'pill warn' : 'pill'}>{t(`stWo${w.status}` as Key, lang)}</span>
                {w.decidedName ? <span className="muted small"> · {w.decidedName}</span> : null}</span>
              {canApprove && w.status === 'PENDING' && (
                <span className="actions">
                  <button type="button" className="btn" aria-label={`${t('stApprove', lang)}: ${w.itemName} ${w.batchNo}`} onClick={() => void decide(w, true)}>{t('stApprove', lang)}</button>
                  <button type="button" className="btn ghost" aria-label={`${t('stReject', lang)}: ${w.itemName} ${w.batchNo}`} onClick={() => void decide(w, false)}>{t('stReject', lang)}</button>
                </span>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
