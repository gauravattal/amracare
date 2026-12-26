// DEV-055 ward store indents and par levels (handbook 9ao). Ward stores keep a par level of each item; when stock there
// falls below the minimum the item goes on the store's indent by itself. Nurses see their indents and ask for more;
// the store issues them (STOCK_ADJUST) and sets the par levels (STOCK_ADJUST or DRUG_MANAGE).
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  cancelIndent, issueIndent, listIndents, listParLevels, listStockLocations, requestIndent, searchStockItems, setParLevel,
  type Indent, type Location, type ParLevel, type StockItem,
} from '../api/generated/amracare';
import { ApiProblem } from '../api/client';
import { fill } from '../appointments/appointments';
import { t, type Lang } from '../i18n';
import { defaultGive, indentProblem, parError, supplyStores, wardStores } from './indents';
import { baseUnitText, type BaseUnit } from './stock';

type Msg = { ok: boolean; text: string } | null;
const unit = (u: string, lang: Lang) => baseUnitText(u as BaseUnit, lang);

function useLocations(): Location[] {
  const [l, setL] = useState<Location[]>([]);
  useEffect(() => { listStockLocations().then((r) => setL(r.data as Location[])).catch(() => setL([])); }, []);
  return l;
}

/** Find an item by name; picks one. */
export function ItemPicker({ lang, label, value, onPick }: { lang: Lang; label: string; value: StockItem | null; onPick: (i: StockItem | null) => void }) {
  const [q, setQ] = useState('');
  const [list, setList] = useState<StockItem[]>([]);
  const id = useId();
  useEffect(() => {
    if (q.trim().length < 2) { setList([]); return; }
    const h = setTimeout(() => { searchStockItems({ q: q.trim(), limit: 10 }).then((r) => setList((r.data as StockItem[]).filter((i) => i.active))).catch(() => setList([])); }, 250);
    return () => clearTimeout(h);
  }, [q]);
  if (value) return (
    <div className="field"><span>{label}</span><span><strong>{value.name}</strong> <button type="button" className="btn ghost" onClick={() => { onPick(null); setQ(''); }}>{t('inChangeItem', lang)}</button></span></div>
  );
  return (
    <div className="field"><label htmlFor={`${id}-q`}>{label}</label>
      <input id={`${id}-q`} value={q} onChange={(e) => setQ(e.target.value)} autoComplete="off" />
      {list.length > 0 && <ul className="note-versions" aria-label={t('inMatches', lang)}>{list.map((i) =>
        <li key={i.id}><button type="button" className="btn ghost" onClick={() => onPick(i)}>{fill(t('inPick', lang), { item: i.name })}</button></li>)}</ul>}
    </div>
  );
}

export function IndentsPanel({ lang, canIssue, canRequest, stamp, onStock }: { lang: Lang; canIssue: boolean; canRequest: boolean; stamp: number; onStock?: () => void }) {
  const [list, setList] = useState<Indent[] | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const [tick, setTick] = useState(0);
  const locations = useLocations();
  const id = useId();
  const load = useCallback(() => { listIndents({}).then((r) => setList(r.data as Indent[])).catch(() => setList(null)); }, []);
  useEffect(load, [load, stamp, tick]);
  const done = (text: string) => { setMsg({ ok: true, text }); setTick((n) => n + 1); onStock?.(); };
  if (!list) return null;   // like the other lists here: nothing when it cannot be read
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('inTitle', lang)}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {(list.length === 0 ? <p className="muted">{t('inNone', lang)}</p> : (
        <ul className="note-versions">
          {list.map((i) => <IndentRow key={i.id} lang={lang} i={i} canIssue={canIssue} onDone={done} onError={(x) => setMsg({ ok: false, text: indentProblem(x, lang) })} />)}
        </ul>
      ))}
      {canRequest && <RequestForm lang={lang} locations={locations} onDone={(i, item) => done(fill(t('inAsked', lang), { item, number: i.number }))}
        onError={(x) => setMsg({ ok: false, text: indentProblem(x, lang) })} />}
    </section>
  );
}

function IndentRow({ lang, i, canIssue, onDone, onError }: { lang: Lang; i: Indent; canIssue: boolean; onDone: (text: string) => void; onError: (x: unknown) => void }) {
  const [give, setGive] = useState<Record<string, string>>(() => Object.fromEntries(i.lines.map((l) => [l.id, String(defaultGive(l))])));
  const [cancelling, setCancelling] = useState(false);
  const [note, setNote] = useState('');
  const id = useId();
  const issue = (e: FormEvent) => {
    e.preventDefault();
    const lines = i.lines.map((l) => ({ lineId: l.id, units: Number(give[l.id] ?? '0') }));
    if (lines.some((l) => !Number.isInteger(l.units) || l.units < 0)) { onError(new ApiProblem(400, {})); return; }
    void issueIndent(i.id, { lines }).then(() => onDone(fill(t('inIssued', lang), { number: i.number, ward: i.locationName }))).catch(onError);
  };
  return (
    <li aria-label={fill(t('inIndentRow', lang), { number: i.number })}>
      <div><strong>{i.number}</strong> · {fill(t('inFromTo', lang), { from: i.supplyLocationName, to: i.locationName })} · {i.auto ? t('inAuto', lang) : t('inByHand', lang)}</div>
      <form className="stack" noValidate onSubmit={issue} aria-label={fill(t('inIssueFor', lang), { number: i.number })}>
        <div className="table-wrap"><table className="count-table">
          <thead><tr><th scope="col">{t('inItem', lang)}</th><th scope="col">{t('inAskedFor', lang)}</th><th scope="col">{t('inOnWard', lang)}</th>
            {canIssue && <><th scope="col">{t('inInStore', lang)}</th><th scope="col">{t('inGive', lang)}</th></>}</tr></thead>
          <tbody>{i.lines.map((l) => (
            <tr key={l.id}>
              <td>{l.itemName}{l.auto ? '' : ` · ${t('inByHand', lang)}`}{l.note ? ` · ${l.note}` : ''}</td>
              <td>{l.requestedUnits} {unit(l.baseUnit, lang)}</td>
              <td>{l.onHand}</td>
              {canIssue && <><td>{l.availableAtSupply}</td>
                <td><label className="sr-only" htmlFor={`${id}-${l.id}`}>{fill(t('inGiveOf', lang), { item: l.itemName })}</label>
                  <input id={`${id}-${l.id}`} className="qty" inputMode="numeric" value={give[l.id] ?? ''} onChange={(e) => setGive({ ...give, [l.id]: e.target.value })} /></td></>}
            </tr>
          ))}</tbody>
        </table></div>
        {canIssue && <div className="actions">
          <button type="submit" className="btn">{fill(t('inIssue', lang), { number: i.number })}</button>
          <button type="button" className="btn ghost" onClick={() => setCancelling(!cancelling)}>{fill(t('inCancel', lang), { number: i.number })}</button>
        </div>}
      </form>
      {cancelling && (
        <form className="stack" noValidate aria-label={fill(t('inCancel', lang), { number: i.number })}
          onSubmit={(e) => { e.preventDefault(); void cancelIndent(i.id, { note: note.trim() }).then(() => onDone(fill(t('inCancelled', lang), { number: i.number }))).catch(onError); }}>
          <label htmlFor={`${id}-n`}>{t('inCancelWhy', lang)}</label>
          <input id={`${id}-n`} maxLength={200} value={note} onChange={(e) => setNote(e.target.value)} />
          <div className="actions"><button type="submit" className="btn">{t('inCancelButton', lang)}</button></div>
        </form>
      )}
    </li>
  );
}

function RequestForm({ lang, locations, onDone, onError }: { lang: Lang; locations: Location[]; onDone: (i: Indent, item: string) => void; onError: (x: unknown) => void }) {
  const wards = wardStores(locations), supplies = supplyStores(locations);
  const [ward, setWard] = useState('');
  const [supply, setSupply] = useState('');
  const [item, setItem] = useState<StockItem | null>(null);
  const [units, setUnits] = useState('');
  const [err, setErr] = useState('');
  const id = useId();
  if (wards.length === 0) return null;
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const n = Number(units);
    if (!item || !Number.isInteger(n) || n < 1) { setErr(t('inErrRequest', lang)); return; }
    try {
      const r = (await requestIndent({ locationId: ward || wards[0].id, supplyLocationId: supply || undefined, itemId: item.id, units: n })).data as Indent;
      setErr(''); setItem(null); setUnits(''); onDone(r, item.name);
    } catch (x) { setErr(''); onError(x); }
  };
  return (
    <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('inAskMore', lang)}>
      <h3 className="plain">{t('inAskMore', lang)}</h3>
      <div className="rx-grid">
        <div className="field"><label htmlFor={`${id}-w`}>{t('inWardStore', lang)}</label>
          <select id={`${id}-w`} value={ward || wards[0].id} onChange={(e) => setWard(e.target.value)}>{wards.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-s`}>{t('inSupply', lang)}</label>
          <select id={`${id}-s`} value={supply} onChange={(e) => setSupply(e.target.value)}>
            <option value="">{t('inSupplyPar', lang)}</option>{supplies.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
        <div className="field"><label htmlFor={`${id}-u`}>{t('inHowMany', lang)}</label><input id={`${id}-u`} inputMode="numeric" value={units} onChange={(e) => setUnits(e.target.value)} /></div>
      </div>
      <ItemPicker lang={lang} label={t('inItem', lang)} value={item} onPick={setItem} />
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn">{t('inAskButton', lang)}</button></div>
    </form>
  );
}

export function ParLevelsPanel({ lang, stamp }: { lang: Lang; stamp: number }) {
  const locations = useLocations();
  const wards = wardStores(locations), supplies = supplyStores(locations);
  const [pars, setPars] = useState<ParLevel[]>([]);
  const [f, setF] = useState({ ward: '', supply: '', min: '', par: '' });
  const [item, setItem] = useState<StockItem | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const [tick, setTick] = useState(0);
  const id = useId();
  const [failed, setFailed] = useState(false);
  useEffect(() => { listParLevels({}).then((r) => { setPars(r.data as ParLevel[]); setFailed(false); }).catch(() => setFailed(true)); }, [stamp, tick]);
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const bad = parError(f.min, f.par);
    if (!item || bad) { setMsg({ ok: false, text: t(bad ?? 'inErrRequest', lang) }); return; }
    try {
      const p = (await setParLevel({ locationId: f.ward || wards[0].id, itemId: item.id, supplyLocationId: f.supply || supplies[0].id, minUnits: Number(f.min), parUnits: Number(f.par) })).data as ParLevel;
      setMsg({ ok: true, text: fill(t(p.below ? 'inParSetLow' : 'inParSet', lang), { item: p.itemName, ward: p.locationName }) });
      setItem(null); setF({ ...f, min: '', par: '' }); setTick((n) => n + 1);
    } catch (x) { setMsg({ ok: false, text: indentProblem(x, lang) }); }
  };
  if (failed) return null;
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('inParTitle', lang)}</h2>
      {pars.length === 0 ? <p className="muted">{t('inParNone', lang)}</p> : (
        <div className="table-wrap"><table className="count-table">
          <thead><tr><th scope="col">{t('inWardStore', lang)}</th><th scope="col">{t('inItem', lang)}</th><th scope="col">{t('inParCols', lang)}</th><th scope="col">{t('inOnWard', lang)}</th><th scope="col">{t('inSupply', lang)}</th></tr></thead>
          <tbody>{pars.map((p) => (
            <tr key={`${p.locationId}-${p.itemId}`}>
              <td>{p.locationName}</td><td>{p.itemName}{p.active ? '' : ` · ${t('inOff', lang)}`}</td>
              <td>{fill(t('inParCell', lang), { min: String(p.minUnits ?? 0), par: String(p.parUnits ?? 0), unit: unit(p.baseUnit, lang) })}</td>
              <td>{p.below ? <span className="flag critical">{fill(t('inBelow', lang), { n: String(p.usable ?? 0) })}</span> : p.usable}</td>
              <td>{p.supplyLocationName}</td>
            </tr>
          ))}</tbody>
        </table></div>
      )}
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {wards.length === 0 || supplies.length === 0 ? <p className="muted">{t('inParNeedStores', lang)}</p> : (
        <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('inParSetTitle', lang)}>
          <h3 className="plain">{t('inParSetTitle', lang)}</h3>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-w`}>{t('inWardStore', lang)}</label>
              <select id={`${id}-w`} value={f.ward || wards[0].id} onChange={(e) => setF({ ...f, ward: e.target.value })}>{wards.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-s`}>{t('inSupply', lang)}</label>
              <select id={`${id}-s`} value={f.supply || supplies[0].id} onChange={(e) => setF({ ...f, supply: e.target.value })}>{supplies.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-m`}>{t('inMin', lang)}</label><input id={`${id}-m`} inputMode="numeric" value={f.min} onChange={(e) => setF({ ...f, min: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-p`}>{t('inPar', lang)}</label><input id={`${id}-p`} inputMode="numeric" value={f.par} onChange={(e) => setF({ ...f, par: e.target.value })} /></div>
          </div>
          <ItemPicker lang={lang} label={t('inItem', lang)} value={item} onPick={setItem} />
          <div className="actions"><button type="submit" className="btn">{t('inParSave', lang)}</button></div>
        </form>
      )}
    </section>
  );
}
