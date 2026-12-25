// DEV-054 consumables at the bedside (handbook 9an): the nurse scans a consumable's barcode (or chooses it by hand) and
// the stock leaves the chosen store while the patient is charged, together. A scan made by mistake is undone within a day.
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import {
  listBedsideStock, listIpdCharges, listStockLocations, undoConsumable, useConsumable as postConsumable,
  type Admission, type BedsideItem, type IpdCharges, type Location,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { bedDays, bedsideLocations, consumableProblem, consumablesTotal, scans, type Scan } from './consumables';
import { istTime } from './round';

type Msg = { ok: boolean; text: string } | null;

export function ConsumablesPanel({ lang, a }: { lang: Lang; a: Admission }) {
  const [charges, setCharges] = useState<IpdCharges | null>(null);
  const [locations, setLocations] = useState<Location[]>([]);
  const [loc, setLoc] = useState('');
  const [code, setCode] = useState('');
  const [qty, setQty] = useState('1');
  const [byHand, setByHand] = useState(false);
  const [msg, setMsg] = useState<Msg>(null);
  const scanRef = useRef<HTMLInputElement>(null);
  const id = useId();
  useEffect(() => {
    listIpdCharges(a.id).then((r) => setCharges(r.data as IpdCharges)).catch((x) => setMsg({ ok: false, text: consumableProblem(x, lang) }));
    listStockLocations().then((r) => { const l = bedsideLocations(r.data as Location[]); setLocations(l); setLoc((cur) => cur || l[0]?.id || ''); }).catch(() => setLocations([]));
  }, [a.id, lang]);

  const use = async (body: { barcode?: string; itemId?: string; qty: number }, name: string) => {
    try {
      const r = (await postConsumable(a.id, { locationId: loc, ...body })).data as IpdCharges;
      setCharges(r);
      const last = scans(r.lines)[0];
      setMsg({ ok: true, text: fill(t('cuAdded', lang), { item: last?.description ?? name, amount: last?.amount ?? '' }) });
      setCode(''); setQty('1');
    } catch (x) { setMsg({ ok: false, text: consumableProblem(x, lang) }); setCode(''); }
    scanRef.current?.focus();
  };
  const scan = (e: FormEvent) => {
    e.preventDefault();
    const n = Number(qty);
    if (!code.trim() || !Number.isInteger(n) || n < 1 || n > 100) { setMsg({ ok: false, text: t('cuErrInput', lang) }); return; }
    void use({ barcode: code.trim(), qty: n }, code.trim());
  };
  const list = charges ? scans(charges.lines.filter((l) => l.kind === 'CONSUMABLE')) : [];
  return (
    <section className="panel stack wide" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('cuTitle', lang)}</h2>
      {locations.length === 0 ? <p className="muted">{t('cuNoStore', lang)}</p> : (
        <form className="stack lab-form" noValidate onSubmit={scan} aria-label={fill(t('cuScanFor', lang), { name: a.patientName })}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-l`}>{t('cuFrom', lang)}</label>
              <select id={`${id}-l`} value={loc} onChange={(e) => setLoc(e.target.value)}>{locations.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-c`}>{t('cuScan', lang)}</label>
              <input id={`${id}-c`} ref={scanRef} autoComplete="off" value={code} onChange={(e) => setCode(e.target.value)} /></div>
            <div className="field"><label htmlFor={`${id}-q`}>{t('cuPacks', lang)}</label>
              <input id={`${id}-q`} inputMode="numeric" value={qty} onChange={(e) => setQty(e.target.value)} /></div>
          </div>
          <div className="actions">
            <button type="submit" className="btn">{t('cuAdd', lang)}</button>
            <button type="button" className="btn ghost" aria-expanded={byHand} onClick={() => setByHand(!byHand)}>{t('cuByHand', lang)}</button>
          </div>
        </form>
      )}
      {byHand && loc && <ChooseByHand lang={lang} locationId={loc} onUse={(item, n) => void use({ itemId: item.itemId, qty: n }, item.name)} />}
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {charges && (list.length === 0 ? <p className="muted">{t('cuNone', lang)}</p> : (
        <>
          <ul className="note-versions" aria-label={t('cuUsed', lang)}>
            {list.map((s) => <ScanRow key={s.groupId} lang={lang} a={a} s={s} onDone={(r, text) => { setCharges(r); setMsg({ ok: true, text }); }}
              onError={(x) => setMsg({ ok: false, text: consumableProblem(x, lang) })} />)}
          </ul>
          <p><strong>{fill(t('cuTotal', lang), { amount: consumablesTotal(charges.lines) })}</strong></p>
        </>
      ))}
    </section>
  );
}

function ScanRow({ lang, a, s, onDone, onError }: { lang: Lang; a: Admission; s: Scan; onDone: (r: IpdCharges, text: string) => void; onError: (x: unknown) => void }) {
  const [asking, setAsking] = useState(false);
  const [reason, setReason] = useState('');
  const [err, setErr] = useState('');
  const id = useId();
  const head = `${istTime(s.at)} · ${s.description} · ${fill(t('cuUnits', lang), { n: String(Math.abs(s.units)) })} · ₹${s.amount}`;
  return (
    <li aria-label={s.reversal ? fill(t('cuUndoneRow', lang), { item: s.description }) : s.description}>
      <div>{s.reversal ? <span className="muted">{t('cuUndoneTag', lang)} · </span> : null}{head}</div>
      <div className="muted">{[s.by, s.batches.length ? fill(t('cuBatches', lang), { batches: s.batches.join(', ') }) : '', s.reason ?? '', s.undone ? t('cuWasUndone', lang) : ''].filter(Boolean).join(' · ')}</div>
      {s.undo && !s.reversal && !s.undone && (!asking
        ? <button type="button" className="btn ghost" onClick={() => setAsking(true)}>{fill(t('cuUndo', lang), { item: s.description })}</button>
        : (
          <form className="stack" noValidate aria-label={fill(t('cuUndo', lang), { item: s.description })} onSubmit={(e) => {
            e.preventDefault();
            if (reason.trim().length < 3) { setErr(t('cuErrReason', lang)); return; }
            void undoConsumable(a.id, s.groupId, { reason: reason.trim() })
              .then((r) => { setAsking(false); onDone(r.data as IpdCharges, fill(t('cuUndoneMsg', lang), { item: s.description })); }).catch(onError);
          }}>
            <label htmlFor={`${id}-r`}>{t('cuUndoWhy', lang)}</label>
            <input id={`${id}-r`} maxLength={200} value={reason} onChange={(e) => setReason(e.target.value)} />
            {err && <p role="alert" className="notice">{err}</p>}
            <div className="actions"><button type="submit" className="btn">{t('cuUndoButton', lang)}</button><button type="button" className="btn ghost" onClick={() => setAsking(false)}>{t('cancel', lang)}</button></div>
          </form>
        ))}
    </li>
  );
}

function ChooseByHand({ lang, locationId, onUse }: { lang: Lang; locationId: string; onUse: (item: BedsideItem, units: number) => void }) {
  const [q, setQ] = useState('');
  const [items, setItems] = useState<BedsideItem[]>([]);
  const [units, setUnits] = useState<Record<string, string>>({});
  const id = useId();
  useEffect(() => {
    const h = setTimeout(() => { listBedsideStock({ locationId, q: q.trim() || undefined }).then((r) => setItems(r.data as BedsideItem[])).catch(() => setItems([])); }, 250);
    return () => clearTimeout(h);
  }, [locationId, q]);
  return (
    <div className="stack" role="group" aria-label={t('cuByHand', lang)}>
      <div className="field"><label htmlFor={`${id}-q`}>{t('cuFind', lang)}</label><input id={`${id}-q`} value={q} onChange={(e) => setQ(e.target.value)} /></div>
      {items.length === 0 ? <p className="muted">{t('cuNothingHere', lang)}</p> : (
        <ul className="note-versions">
          {items.map((i) => (
            <li key={i.itemId}>
              <span>{i.name} · {fill(t('cuLeft', lang), { n: String(i.available), unit: i.baseUnit.toLowerCase() })} · ₹{i.unitPrice}</span>
              <div className="actions">
                <label className="sr-only" htmlFor={`${id}-${i.itemId}`}>{fill(t('cuHowMany', lang), { item: i.name })}</label>
                <input id={`${id}-${i.itemId}`} className="qty" inputMode="numeric" value={units[i.itemId] ?? '1'} onChange={(e) => setUnits({ ...units, [i.itemId]: e.target.value })} />
                <button type="button" className="btn ghost" onClick={() => {
                  const n = Number(units[i.itemId] ?? '1');
                  if (Number.isInteger(n) && n >= 1 && n <= 100) onUse(i, n);
                }}>{fill(t('cuUseItem', lang), { item: i.name })}</button>
              </div>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** DEV-056 the bed days charged so far (handbook 9ap), and every in-patient charge together. */
export function BedDaysPanel({ lang, a, stamp }: { lang: Lang; a: Admission; stamp?: number }) {
  const [charges, setCharges] = useState<IpdCharges | null>(null);
  const id = useId();
  useEffect(() => { listIpdCharges(a.id).then((r) => setCharges(r.data as IpdCharges)).catch(() => setCharges(null)); }, [a.id, stamp]);
  if (!charges) return null;
  const days = bedDays(charges.lines);
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('bdCharged', lang)}</h2>
      {days.length === 0 ? <p className="muted">{t('bdNone', lang)}</p> : (
        <ul className="note-versions" aria-label={t('bdCharged', lang)}>
          {days.map((d) => <li key={d.id}>{d.description} · ₹{d.amount}</li>)}
        </ul>
      )}
      <p><strong>{fill(t('bdAll', lang), { amount: charges.total })}</strong></p>
    </section>
  );
}
