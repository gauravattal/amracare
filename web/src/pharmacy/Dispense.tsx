// DEV-037 dispensing on the Pharmacy & store screen (DISPENSE), handbook 9t: prescriptions changed after dispensing
// (EC-19), the day's signed prescriptions, giving medicines line by line (soonest expiry or a chosen or scanned batch,
// a substitute with its reason), what was given with batches and prices, and the Schedule H1 register to print.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { apiBlob } from '../api/client';
import {
  dispense, getRxToDispense, getStockItemByBarcode, listAvailableStock, listDispenseAlerts, listDispenseQueue, listStockLocations,
  type Alert, type Balance, type Dispensation, type Location, type RxLine, type RxToDispense, type StockItem,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { dispenseProblem, doseText, toGive } from './dispense';
import { balanceText } from './stock';

const todayIst = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });

export function Dispense({ lang, onStock }: { lang: Lang; onStock: () => void }) {
  const [day, setDay] = useState(todayIst());
  const [list, setList] = useState<RxToDispense[] | null>(null);
  const [alerts, setAlerts] = useState<Alert[]>([]);
  const [open, setOpen] = useState<RxToDispense | null>(null);
  const id = useId();
  const load = useCallback(() => {
    listDispenseQueue({ day }).then((r) => setList(r.data as RxToDispense[])).catch(() => setList([]));
    listDispenseAlerts().then((r) => setAlerts(r.data as Alert[])).catch(() => setAlerts([]));
  }, [day]);
  useEffect(load, [load]);
  const openRx = async (prescriptionId: string) => { setOpen((await getRxToDispense(prescriptionId)).data as RxToDispense); };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('dTitle', lang)}</h2>
      {alerts.length > 0 && (
        <div className="notice stack" role="region" aria-label={t('dAlerts', lang)}>
          <strong>{t('dAlerts', lang)}</strong>
          <ul className="results">
            {alerts.map((a) => (
              <li key={a.id}><span>{fill(t('dAlertLine', lang), { patient: a.patientName, from: a.dispensedVersion, to: a.newVersion })}{a.reason ? ` · ${a.reason}` : ''}</span>
                <button type="button" className="btn" onClick={() => void openRx(a.prescriptionId)}>{`${t('nOpen', lang)}: ${a.patientName}`}</button></li>
            ))}
          </ul>
        </div>
      )}
      {open ? (
        <RxDispense lang={lang} rx={open} onClose={() => { setOpen(null); load(); }} onStock={onStock} />
      ) : (
        <>
          <div className="field inline"><label htmlFor={`${id}-d`}>{t('dDay', lang)}</label><input id={`${id}-d`} type="date" value={day} onChange={(e) => setDay(e.target.value)} /></div>
          {list === null ? <p role="status" className="muted">{t('loading', lang)}</p> : list.length === 0 ? <p className="muted">{t('dNone', lang)}</p> : (
            <ul className="results" aria-label={t('dTitle', lang)}>
              {list.map((r) => {
                const given = r.lines.every((l) => l.dispensedQty > 0);
                return (
                  <li key={r.prescriptionId}>
                    <span><strong>{r.patientName}</strong>{r.patientNumber ? ` · ${r.patientNumber}` : ''} · {r.doctorName}
                      {' · '}{new Date(r.signedAt).toLocaleTimeString('en-IN', { timeZone: 'Asia/Kolkata', hour: '2-digit', minute: '2-digit' })}
                      {r.changedAfterDispensing && <span className="flag critical">{t('dChanged', lang)}</span>}
                      {!r.changedAfterDispensing && given && <span className="pill">{t('dGiven', lang)}</span>}<br />
                      <span className="muted small">{r.lines.map((l) => l.drugName).join(' · ')}</span></span>
                    <button type="button" className="btn ghost" aria-label={`${t('nOpen', lang)}: ${r.patientName}`} onClick={() => setOpen(r)}>{t('nOpen', lang)}</button>
                  </li>
                );
              })}
            </ul>
          )}
        </>
      )}
      <H1Register lang={lang} />
    </section>
  );
}

interface Pick { give: boolean; qty: string; batchId: string; item: StockItem | null; reason: string }

function RxDispense({ lang, rx, onClose, onStock }: { lang: Lang; rx: RxToDispense; onClose: () => void; onStock: () => void }) {
  const [locations, setLocations] = useState<Location[]>([]);
  const [locationId, setLocationId] = useState('');
  const [picks, setPicks] = useState<Pick[]>(rx.lines.map((l) => ({ give: l.stockItemId != null && toGive(l) !== '0', qty: toGive(l), batchId: '', item: null, reason: '' })));
  const [done, setDone] = useState<Dispensation | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  useEffect(() => {
    listStockLocations({}).then((r) => {
      const ls = (r.data as Location[]).filter((l) => l.active && l.kind !== 'QUARANTINE');
      setLocations(ls);
      setLocationId((cur) => cur || (ls.find((l) => l.kind === 'DISPENSARY') ?? ls[0])?.id || '');
    }).catch(() => setLocations([]));
  }, []);
  const setPick = (i: number, p: Partial<Pick>) => setPicks((ps) => ps.map((x, n) => (n === i ? { ...x, ...p } : x)));
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    const lines = [];
    for (const [i, l] of rx.lines.entries()) {
      const p = picks[i];
      if (!p.give) continue;
      const itemId = p.item?.id ?? l.stockItemId;
      const n = Number(p.qty);
      if (!itemId || !Number.isInteger(n) || n < 1) { setError(t('dLineInput', lang)); return; }
      const substitute = p.item != null && p.item.drugId !== l.drugId;
      if (substitute && !p.reason.trim()) { setError(t('errSubReason', lang)); return; }
      lines.push({ rxLine: l.line, itemId, batchId: p.batchId || undefined, qty: n, substitutionReason: substitute ? p.reason.trim() : undefined });
    }
    if (lines.length === 0) { setError(t('dNothing', lang)); return; }
    try {
      setDone((await dispense({ prescriptionId: rx.prescriptionId, version: rx.version, locationId, lines })).data as Dispensation);
      onStock();
    } catch (x) { setError(dispenseProblem(x, lang)); }
  };
  if (done) return (
    <div className="stack" role="region" aria-label={t('dDone', lang)}>
      <p role="status" className="success">{fill(t('dDoneLine', lang), { number: done.number, total: done.total })}</p>
      <ul className="note-versions">
        {done.lines.map((l) => <li key={l.lineNo}>{fill(t('dGivenLine', lang), { item: l.itemName, qty: l.qty, batch: l.batchNo, month: l.expiryMonth, price: l.price })}
          {l.substitutedFor ? ` · ${fill(t('dInsteadOf', lang), { drug: l.substitutedFor })}` : ''}</li>)}
      </ul>
      <div className="actions"><button type="button" className="btn" onClick={onClose}>{t('dBack', lang)}</button></div>
    </div>
  );
  return (
    <form className="stack" noValidate onSubmit={(e) => void submit(e)} aria-label={fill(t('dFor', lang), { patient: rx.patientName })}>
      <h3 className="plain">{fill(t('dFor', lang), { patient: rx.patientName })}</h3>
      <p className="small">{rx.doctorName} · {fill(t('dVersion', lang), { v: rx.version })}{rx.reason ? ` · ${rx.reason}` : ''}</p>
      {rx.changedAfterDispensing && <p className="notice">{fill(t('dChangedNote', lang), { v: rx.dispensedVersion ?? 0 })}</p>}
      <div className="field inline"><label htmlFor={`${id}-l`}>{t('dFrom', lang)}</label>
        <select id={`${id}-l`} value={locationId} onChange={(e) => setLocationId(e.target.value)}>
          {locations.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
      {rx.lines.map((l, i) => <DispenseLine key={l.line} lang={lang} line={l} pick={picks[i]} locationId={locationId} onChange={(p) => setPick(i, p)} />)}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button type="submit" className="btn primary">{t('dGive', lang)}</button>
        <button type="button" className="btn ghost" onClick={onClose}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

function DispenseLine({ lang, line, pick, locationId, onChange }: { lang: Lang; line: RxLine; pick: Pick; locationId: string; onChange: (p: Partial<Pick>) => void }) {
  const [batches, setBatches] = useState<Balance[]>([]);
  const [scan, setScan] = useState('');
  const [scanNote, setScanNote] = useState<string | null>(null);
  const id = useId();
  const itemId = pick.item?.id ?? line.stockItemId;
  useEffect(() => {
    if (!itemId || !locationId) { setBatches([]); return; }
    listAvailableStock({ itemId, locationId }).then((r) => setBatches(r.data as Balance[])).catch(() => setBatches([]));
  }, [itemId, locationId]);
  const onScan = async (e: { preventDefault(): void }) => {
    e.preventDefault();
    setScanNote(null);
    try {
      const it = (await getStockItemByBarcode(scan.trim())).data as StockItem;
      onChange({ item: it.id === line.stockItemId ? null : it, batchId: '', give: true });
      setScanNote(it.id === line.stockItemId ? t('dScanOk', lang) : fill(t('dScanOther', lang), { item: it.name }));
      setScan('');
    } catch { setScanNote(t('dScanUnknown', lang)); }
  };
  const substitute = pick.item != null && pick.item.drugId !== line.drugId;
  const unit = (pick.item?.baseUnit ?? line.baseUnit ?? '').toLowerCase();
  return (
    <fieldset className="calc">
      <legend>{line.line}. {line.drugName}</legend>
      <p className="small">{doseText(line, lang)}{line.instructions ? ` · ${line.instructions}` : ''}{line.dispensedQty > 0 ? ` · ${fill(t('dAlready', lang), { n: line.dispensedQty })}` : ''}</p>
      {!itemId ? <p className="muted small">{t('dNoItem', lang)}</p> : (
        <>
          <label className="choice"><input type="checkbox" checked={pick.give} onChange={(e) => onChange({ give: e.target.checked })} /> {fill(t('dGiveLine', lang), { item: pick.item?.name ?? line.stockItemName ?? '' })}</label>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-q`}>{fill(t('stUnits', lang), { unit })}</label><input id={`${id}-q`} inputMode="numeric" value={pick.qty} onChange={(e) => onChange({ qty: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-b`}>{t('stBatch', lang)}</label>
              <select id={`${id}-b`} value={pick.batchId} onChange={(e) => onChange({ batchId: e.target.value })}>
                <option value="">{t('dSoonest', lang)}</option>
                {batches.map((b) => <option key={b.batchId} value={b.batchId}>{b.batchNo} · {b.expiryDate.slice(0, 7)} · {balanceText(b, lang)}</option>)}</select></div>
          </div>
          {batches.length === 0 && <p className="notice small">{t('dNoStock', lang)}</p>}
          {substitute && (
            <div className="field"><label htmlFor={`${id}-r`}>{fill(t('dSubReason', lang), { item: pick.item?.name ?? '' })}</label>
              <input id={`${id}-r`} value={pick.reason} maxLength={300} onChange={(e) => onChange({ reason: e.target.value })} /></div>
          )}
        </>
      )}
      <div className="actions">
        <div className="field inline"><label htmlFor={`${id}-s`}>{t('dScan', lang)}</label>
          <input id={`${id}-s`} value={scan} autoComplete="off" onChange={(e) => setScan(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') void onScan(e); }} /></div>
        <button type="button" className="btn ghost" onClick={(e) => void onScan(e)}>{t('dScanCheck', lang)}</button>
        {scanNote && <span role="status" className="small">{scanNote}</span>}
      </div>
    </fieldset>
  );
}

function H1Register({ lang }: { lang: Lang }) {
  const [from, setFrom] = useState(todayIst().slice(0, 8) + '01');
  const [to, setTo] = useState(todayIst());
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const print = async () => {
    setError(null);
    try {
      const blob = await apiBlob(`/api/h1-register/print?from=${from}&to=${to}`);
      const url = URL.createObjectURL(new Blob([blob], { type: 'text/html' }));
      const w = window.open(url, '_blank');
      if (w) w.addEventListener('load', () => w.print(), { once: true });
      setTimeout(() => URL.revokeObjectURL(url), 60_000);
    } catch (x) { setError(dispenseProblem(x, lang)); }
  };
  return (
    <fieldset className="calc">
      <legend>{t('dH1', lang)}</legend>
      <div className="actions">
        <div className="field inline"><label htmlFor={`${id}-f`}>{t('dFromDate', lang)}</label><input id={`${id}-f`} type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-t`}>{t('dToDate', lang)}</label><input id={`${id}-t`} type="date" value={to} onChange={(e) => setTo(e.target.value)} /></div>
        <button type="button" className="btn" onClick={() => void print()}>{t('dH1Print', lang)}</button>
      </div>
      {error && <p role="alert" className="notice">{error}</p>}
    </fieldset>
  );
}
