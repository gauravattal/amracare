// DEV-038 on the Pharmacy & store screen, handbook 9u: returns of sealed packs with a credit note (DISPENSE, EC-28),
// stock counts that freeze a location until someone else approves the difference (STOCK_ADJUST / STOCK_APPROVE, EC-29),
// and the return window (SETTINGS_MANAGE).
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { apiBlob } from '../api/client';
import {
  cancelStockCount, decideStockCount, getPharmacySetting, getReturnable, listStockCounts, listStockLocations, recordStockCount, returnMedicines,
  setPharmacySetting, startStockCount, submitStockCount,
  type CreditNote, type Location, type PharmacySetting, type Returnable, type StockCount,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { dispenseProblem, returnError } from './dispense';
import { baseUnitText } from './stock';

async function openHtml(url: string) {
  const blob = await apiBlob(url);
  const href = URL.createObjectURL(new Blob([blob], { type: 'text/html' }));
  const w = window.open(href, '_blank');
  if (w) w.addEventListener('load', () => w.print(), { once: true });
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
}

export function ReturnsDesk({ lang, onStock }: { lang: Lang; onStock: () => void }) {
  const [ref, setRef] = useState('');
  const [r, setR] = useState<Returnable | null>(null);
  const [qty, setQty] = useState<Record<string, string>>({});
  const [reason, setReason] = useState('');
  const [note, setNote] = useState<CreditNote | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const find = async (e: FormEvent) => {
    e.preventDefault();
    setError(null); setNote(null);
    try { setR((await getReturnable({ ref: ref.trim() })).data as Returnable); setQty({}); }
    catch (x) { setR(null); setError(dispenseProblem(x, lang)); }
  };
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!r) return;
    setError(null);
    const lines = [];
    for (const l of r.lines) {
      const bad = returnError(qty[l.dispensationLineId] ?? '', l.qty - l.returned, l.sealedPackUnits);
      if (bad) { setError(t(bad, lang)); return; }
      const n = Number(qty[l.dispensationLineId] ?? '');
      if (n > 0) lines.push({ dispensationLineId: l.dispensationLineId, qty: n });
    }
    if (lines.length === 0 || !reason.trim()) { setError(t('rtNeed', lang)); return; }
    try {
      setNote((await returnMedicines({ dispensationId: r.dispensationId, reason: reason.trim(), lines })).data as CreditNote);
      setR(null); setRef(''); setReason(''); onStock();
    } catch (x) { setError(dispenseProblem(x, lang)); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('rtTitle', lang)}</h2>
      <form className="actions" noValidate onSubmit={(e) => void find(e)} aria-label={t('rtFind', lang)}>
        <div className="field inline"><label htmlFor={`${id}-r`}>{t('rtNumber', lang)}</label><input id={`${id}-r`} value={ref} placeholder="DSP/26-27/000001" onChange={(e) => setRef(e.target.value)} /></div>
        <button type="submit" className="btn">{t('rtFind', lang)}</button>
      </form>
      {note && (
        <div className="actions">
          <p role="status" className="success">{fill(t('rtDone', lang), { number: note.number, credit: note.credit })}</p>
          <button type="button" className="btn" onClick={() => void openHtml(`/api/dispense-returns/${note.id}/credit-note`).catch((x) => setError(dispenseProblem(x, lang)))}>{t('rtPrint', lang)}</button>
        </div>
      )}
      {r && (
        <form className="stack" noValidate onSubmit={(e) => void submit(e)} aria-label={fill(t('rtFor', lang), { number: r.number })}>
          <p className="small"><strong>{r.number}</strong>{r.patientName ? ` · ${r.patientName}` : ''} · {fill(t('rtUntil', lang), { day: r.lastReturnDay })}</p>
          {!r.withinWindow && <p className="notice">{t('errReturnWindow', lang)}</p>}
          {r.lines.map((l) => {
            const left = l.qty - l.returned;
            return (
              <div key={l.dispensationLineId} className="field">
                <label htmlFor={`${id}-${l.dispensationLineId}`}>{fill(t('rtLine', lang), { item: l.itemName, batch: l.batchNo, qty: l.qty, returned: l.returned,
                  unit: baseUnitText(l.baseUnit, lang), pack: l.sealedPackName, n: l.sealedPackUnits })}</label>
                <input id={`${id}-${l.dispensationLineId}`} inputMode="numeric" disabled={!r.withinWindow || !l.restockable || left === 0}
                  value={qty[l.dispensationLineId] ?? ''} onChange={(e) => setQty({ ...qty, [l.dispensationLineId]: e.target.value })} />
                {!l.restockable && <span className="muted small">{t('errReturnBatch', lang)}</span>}
              </div>
            );
          })}
          <div className="field"><label htmlFor={`${id}-why`}>{t('reason', lang)}</label><input id={`${id}-why`} value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></div>
          <div className="actions"><button type="submit" className="btn primary" disabled={!r.withinWindow}>{t('rtGive', lang)}</button></div>
        </form>
      )}
      {error && <p role="alert" className="notice">{error}</p>}
    </section>
  );
}

export function StockCounts({ lang, canCount, canApprove, onStock }: { lang: Lang; canCount: boolean; canApprove: boolean; onStock: () => void }) {
  const [list, setList] = useState<StockCount[] | null>(null);
  const [locations, setLocations] = useState<Location[]>([]);
  const [loc, setLoc] = useState('');
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => { listStockCounts().then((r) => setList(r.data as StockCount[])).catch(() => setList([])); }, []);
  useEffect(load, [load]);
  useEffect(() => { listStockLocations({}).then((r) => setLocations((r.data as Location[]).filter((l) => l.active))).catch(() => setLocations([])); }, []);
  const run = async (f: () => Promise<unknown>, stock = false) => {
    setError(null);
    try { await f(); load(); if (stock) onStock(); } catch (x) { setError(dispenseProblem(x, lang)); }
  };
  const location = loc || locations[0]?.id || '';
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('scTitle', lang)}</h2>
      <p className="muted small">{t('scNote', lang)}</p>
      {canCount && (
        <div className="actions">
          <div className="field inline"><label htmlFor={`${id}-l`}>{t('stLocation', lang)}</label>
            <select id={`${id}-l`} value={location} onChange={(e) => setLoc(e.target.value)}>{locations.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
          <button type="button" className="btn" onClick={() => void run(() => startStockCount({ locationId: location }), true)}>{t('scStart', lang)}</button>
        </div>
      )}
      {error && <p role="alert" className="notice">{error}</p>}
      {list !== null && list.length === 0 && <p className="muted">{t('scNone', lang)}</p>}
      {(list ?? []).map((c) => <CountCard key={c.id} lang={lang} count={c} canCount={canCount} canApprove={canApprove} run={run} />)}
    </section>
  );
}

function CountCard({ lang, count, canCount, canApprove, run }: {
  lang: Lang; count: StockCount; canCount: boolean; canApprove: boolean; run: (f: () => Promise<unknown>, stock?: boolean) => Promise<void>;
}) {
  const [entries, setEntries] = useState<Record<string, string>>(() => Object.fromEntries(count.lines.map((l) => [l.id, l.counted == null ? '' : String(l.counted)])));
  const id = useId();
  const save = () => run(() => recordStockCount(count.id, { entries: count.lines.filter((l) => entries[l.id] !== '' && entries[l.id] != null)
    .map((l) => ({ lineId: l.id, counted: Number(entries[l.id]) })) }));
  const open = count.status === 'OPEN';
  return (
    <fieldset className="calc" aria-label={`${count.locationName} · ${t(`scSt${count.status}` as Key, lang)}`}>
      <legend>{count.locationName} · <span className={open || count.status === 'SUBMITTED' ? 'pill warn' : 'pill'}>{t(`scSt${count.status}` as Key, lang)}</span>
        {' '}<span className="muted small">{count.startedName}</span></legend>
      <table className="count-table">
        <thead><tr><th scope="col">{t('stBatch', lang)}</th>{!open && <th scope="col">{t('scExpected', lang)}</th>}<th scope="col">{t('scCounted', lang)}</th>{!open && <th scope="col">{t('scDiff', lang)}</th>}</tr></thead>
        <tbody>
          {count.lines.map((l) => (
            <tr key={l.id}>
              <th scope="row">{l.itemName} · {l.batchNo} · {l.expiryMonth}</th>
              {!open && <td>{l.expected}</td>}
              <td>{open && canCount
                ? <input aria-label={`${t('scCounted', lang)}: ${l.itemName} ${l.batchNo} (${baseUnitText(l.baseUnit, lang)})`} inputMode="numeric" value={entries[l.id] ?? ''}
                    onChange={(e) => setEntries({ ...entries, [l.id]: e.target.value })} />
                : l.counted}</td>
              {!open && <td className={l.difference ? 'flag critical' : ''}>{l.difference != null && l.difference > 0 ? `+${l.difference}` : l.difference}</td>}
            </tr>
          ))}
        </tbody>
      </table>
      <div className="actions">
        {open && canCount && <>
          <button type="button" className="btn" onClick={() => void save()}>{t('scSave', lang)}</button>
          <button type="button" className="btn primary" onClick={() => void run(async () => { await recordStockCount(count.id, { entries: count.lines.filter((l) => (entries[l.id] ?? '') !== '')
            .map((l) => ({ lineId: l.id, counted: Number(entries[l.id]) })) }).catch(() => undefined); await submitStockCount(count.id, { version: count.version }); })}>{t('scSubmit', lang)}</button>
        </>}
        {count.status === 'SUBMITTED' && canApprove && <>
          <button type="button" className="btn primary" onClick={() => void run(() => decideStockCount(count.id, { approve: true, version: count.version }), true)}>{fill(t('scApprove', lang), { loc: count.locationName })}</button>
          <button type="button" className="btn ghost" onClick={() => void run(() => decideStockCount(count.id, { approve: false, version: count.version }), true)}>{t('stReject', lang)}</button>
        </>}
        {(open || count.status === 'SUBMITTED') && canCount && <button type="button" className="btn ghost" onClick={() => void run(() => cancelStockCount(count.id, { version: count.version }), true)}>{t('scCancel', lang)}</button>}
      </div>
      {count.decisionNote && <p className="small">{count.decidedName}: {count.decisionNote}</p>}
    </fieldset>
  );
}

export function PharmacySettings({ lang }: { lang: Lang }) {
  const [days, setDays] = useState('');
  const [alertDays, setAlertDays] = useState('');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const id = useId();
  useEffect(() => {
    getPharmacySetting().then((r) => { const p = r.data as PharmacySetting; setDays(String(p.returnWindowDays)); setAlertDays(String(p.expiryAlertDays ?? 90)); })
      .catch(() => { setDays('7'); setAlertDays('90'); });
  }, []);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const n = Number(days), a = Number(alertDays);
    if (!Number.isInteger(n) || n < 0 || n > 90) { setMsg({ ok: false, text: t('rtWindowBad', lang) }); return; }
    if (!Number.isInteger(a) || a < 7 || a > 365) { setMsg({ ok: false, text: t('alDaysBad', lang) }); return; }
    try { await setPharmacySetting({ returnWindowDays: n, expiryAlertDays: a }); setMsg({ ok: true, text: t('savedChanges', lang) }); }
    catch (x) { setMsg({ ok: false, text: dispenseProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('psTitle', lang)}</h2>
      <form className="actions" noValidate onSubmit={(e) => void save(e)} aria-label={t('psTitle', lang)}>
        <div className="field inline"><label htmlFor={`${id}-d`}>{t('rtWindow', lang)}</label><input id={`${id}-d`} inputMode="numeric" value={days} onChange={(e) => setDays(e.target.value)} /></div>
        <div className="field inline"><label htmlFor={`${id}-a`}>{t('alDays', lang)}</label><input id={`${id}-a`} inputMode="numeric" value={alertDays} onChange={(e) => setAlertDays(e.target.value)} /></div>
        <button type="submit" className="btn">{t('save', lang)}</button>
      </form>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
    </section>
  );
}
