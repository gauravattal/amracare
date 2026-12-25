// DEV-050 the Ward & nursing screen (handbook 9aj): the bed board for everyone who works with patients, the nurse's
// bed moves (ready after cleaning, block and unblock; BED_MANAGE), and setting up bed classes, wards and beds
// (SETTINGS_MANAGE). Admissions (DEV-051) are what make a bed occupied.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  addBedClass, addBeds, addWard, getBedBoard, getHousekeeping, listBedClasses, listChargeItems, markBedCleaned, setBedStatus,
  type Bed, type Housekeeping, type BedBoard, type BedClass, type BedBoardState as BoardState, type ChargeItem, type WardKind,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { IndentsPanel } from '../pharmacy/Indents';
import { bedProblem, parseBedCodes, STATE_KEY, STATE_ORDER } from './beds';

type Msg = { ok: boolean; text: string } | null;
const KINDS: readonly WardKind[] = ['GENERAL', 'ICU', 'MATERNITY', 'PAEDIATRIC', 'PRIVATE', 'OTHER'];
const KIND_KEY: Record<WardKind, Key> = { GENERAL: 'wbKindGENERAL', ICU: 'wbKindICU', MATERNITY: 'wbKindMATERNITY', PAEDIATRIC: 'wbKindPAEDIATRIC', PRIVATE: 'wbKindPRIVATE', OTHER: 'wbKindOTHER' };

export function WardScreen({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const [stamp, setStamp] = useState(0);
  const refresh = useCallback(() => setStamp((s) => s + 1), []);
  return (
    <>
      <h1>{t('ward', lang)}</h1>
      <CleaningPanel lang={lang} stamp={stamp} canMark={permissions.includes('BED_MANAGE')} onChanged={refresh} />
      <BedBoardPanel lang={lang} stamp={stamp} canMove={permissions.includes('BED_MANAGE')} onChanged={refresh} />
      {permissions.includes('BED_MANAGE') && permissions.includes('STOCK_READ') && <IndentsPanel lang={lang} canIssue={false} canRequest stamp={stamp} />}
      {permissions.includes('SETTINGS_MANAGE') && <WardSetup lang={lang} stamp={stamp} onChanged={refresh} />}
    </>
  );
}

// DEV-052: beds waiting to be cleaned, longest first; housekeeping marks each ready, and today's times
function CleaningPanel({ lang, stamp, canMark, onChanged }: { lang: Lang; stamp: number; canMark: boolean; onChanged: () => void }) {
  const [hk, setHk] = useState<Housekeeping | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  useEffect(() => { getHousekeeping().then((r) => setHk(r.data as Housekeeping)).catch(() => setHk(null)); }, [stamp]);
  if (!hk) return null;
  const mark = async (taskId: string, bed: string) => {
    setMsg(null);
    try { await markBedCleaned(taskId); setMsg({ ok: true, text: fill(t('wbNowFree', lang), { bed }) }); onChanged(); }
    catch (x) { setMsg({ ok: false, text: bedProblem(x, lang) }); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{fill(t('hkTitle', lang), { n: hk.open.length })}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {hk.open.length === 0 ? <p className="muted">{t('hkNone', lang)}</p> : (
        <ul className="note-versions" aria-labelledby={`${id}-h`}>
          {hk.open.map((k) => (
            <li key={k.id} aria-label={`${t('wbBed', lang)} ${k.bedCode}`}>
              <strong>{k.wardName} · {t('wbBed', lang)} {k.bedCode}</strong>{' '}
              <span className={k.minutes >= 60 ? 'flag warn' : 'muted'}>{fill(t('hkWaiting', lang), { m: k.minutes })}</span>
              <span className="muted"> · {t(k.reason === 'TRANSFER' ? 'hkTransfer' : 'hkDischarge', lang)}</span>
              {canMark && <div className="actions"><button type="button" className="btn ghost" onClick={() => void mark(k.id, k.bedCode)}>{t('wbReady', lang)}</button></div>}
            </li>
          ))}
        </ul>
      )}
      {hk.averageMinutesToday != null && <p className="muted">{fill(t('hkAverage', lang), { n: hk.doneToday.length, m: hk.averageMinutesToday })}</p>}
    </section>
  );
}

function BedBoardPanel({ lang, stamp, canMove, onChanged }: { lang: Lang; stamp: number; canMove: boolean; onChanged: () => void }) {
  const [board, setBoard] = useState<BedBoard | null>(null);
  const [show, setShow] = useState<BoardState | ''>('');
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  useEffect(() => { getBedBoard().then((r) => setBoard(r.data as BedBoard)).catch((x) => setMsg({ ok: false, text: bedProblem(x, lang) })); }, [stamp, lang]);
  if (!board) return msg ? <p role="alert" className="notice">{msg.text}</p> : null;
  const c = board.counts;
  const count: Record<BoardState, number> = { FREE: c.free, OCCUPIED: c.occupied, DISCHARGE_DUE: c.dischargeDue, CLEANING: c.cleaning, BLOCKED: c.blocked };
  const move = async (b: Bed, status: 'FREE' | 'BLOCKED', reason?: string) => {
    setMsg(null);
    try {
      await setBedStatus(b.id, { status, reason, version: b.version });
      setMsg({ ok: true, text: fill(t(status === 'FREE' ? 'wbNowFree' : 'wbNowBlocked', lang), { bed: b.code }) });
      onChanged();
    } catch (x) { setMsg({ ok: false, text: bedProblem(x, lang) }); }
  };
  return (
    <section className="panel stack wide" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('wbBoard', lang)}</h2>
      <ul className="flags bed-counts" aria-label={t('wbCounts', lang)}>
        {STATE_ORDER.map((s) => <li key={s}><button type="button" className={`flag bed-${s.toLowerCase()}`} aria-pressed={show === s}
          onClick={() => setShow(show === s ? '' : s)}>{t(STATE_KEY[s], lang)}: {count[s]}</button></li>)}
      </ul>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      {board.wards.length === 0 ? <p className="muted">{t('wbNoWards', lang)}</p> : board.wards.map((w) => {
        const beds = w.beds.filter((b) => !show || b.boardState === show);
        return (
          <div key={w.id} className="stack">
            <h3 className="plain" id={`${id}-${w.id}`}>{w.name}{w.floor ? ` · ${w.floor}` : ''} <span className="muted">({t(KIND_KEY[w.kind], lang)})</span></h3>
            {beds.length === 0 ? <p className="muted">{t('wbNoBeds', lang)}</p> : (
              <ul className="bed-grid" aria-labelledby={`${id}-${w.id}`}>
                {beds.map((b) => <BedTile key={b.id} lang={lang} bed={b} canMove={canMove} move={move} />)}
              </ul>
            )}
          </div>
        );
      })}
    </section>
  );
}

function BedTile({ lang, bed, canMove, move }: { lang: Lang; bed: Bed; canMove: boolean; move: (b: Bed, s: 'FREE' | 'BLOCKED', reason?: string) => Promise<void> }) {
  const [blocking, setBlocking] = useState(false);
  const [reason, setReason] = useState('');
  const id = useId();
  const state = t(STATE_KEY[bed.boardState], lang);
  return (
    <li className={`bed bed-${bed.boardState.toLowerCase()}`} aria-label={`${t('wbBed', lang)} ${bed.code}: ${state}`}>
      <strong>{bed.code}</strong>
      <span className="muted">{bed.bedClassName} · ₹{bed.dailyRate}/{t('wbDay', lang)}</span>
      <span className="bed-state">{state}</span>
      {bed.expectedDischargeOn && <span>{fill(t('wbExpected', lang), { date: bed.expectedDischargeOn })}</span>}
      {bed.blockedReason && <span>{bed.blockedReason}</span>}
      {canMove && bed.status === 'CLEANING' && <button type="button" className="btn ghost" onClick={() => void move(bed, 'FREE')}>{t('wbReady', lang)}</button>}
      {canMove && bed.status === 'BLOCKED' && <button type="button" className="btn ghost" onClick={() => void move(bed, 'FREE')}>{t('wbUnblock', lang)}</button>}
      {canMove && bed.status === 'FREE' && !blocking && <button type="button" className="btn ghost" onClick={() => setBlocking(true)}>{t('wbBlock', lang)}</button>}
      {blocking && (
        <form className="stack" noValidate onSubmit={(e) => { e.preventDefault(); void move(bed, 'BLOCKED', reason.trim()).then(() => setBlocking(false)); }}>
          <label htmlFor={`${id}-r`}>{t('wbReason', lang)}</label>
          <input id={`${id}-r`} value={reason} maxLength={200} onChange={(e) => setReason(e.target.value)} />
          <div className="actions">
            <button type="submit" className="btn">{t('wbBlock', lang)}</button>
            <button type="button" className="btn ghost" onClick={() => setBlocking(false)}>{t('cancel', lang)}</button>
          </div>
        </form>
      )}
    </li>
  );
}

function WardSetup({ lang, stamp, onChanged }: { lang: Lang; stamp: number; onChanged: () => void }) {
  const [classes, setClasses] = useState<BedClass[]>([]);
  const [rooms, setRooms] = useState<ChargeItem[]>([]);
  const [board, setBoard] = useState<BedBoard | null>(null);
  const [cls, setCls] = useState({ name: '', charge: '' });
  const [ward, setWard] = useState({ name: '', floor: '', kind: 'GENERAL' as WardKind });
  const [beds, setBeds] = useState({ ward: '', cls: '', codes: '' });
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  useEffect(() => {
    listBedClasses().then((r) => setClasses((r.data as BedClass[]).filter((c) => c.active))).catch(() => setClasses([]));
    listChargeItems().then((r) => setRooms((r.data as ChargeItem[]).filter((c) => c.kind === 'ROOM' && c.active))).catch(() => setRooms([]));
    getBedBoard().then((r) => setBoard(r.data as BedBoard)).catch(() => setBoard(null));
  }, [stamp]);
  const done = (k: Key, vars: Record<string, string | number> = {}) => { setMsg({ ok: true, text: fill(t(k, lang), vars) }); onChanged(); };
  const fail = (x: unknown) => setMsg({ ok: false, text: bedProblem(x, lang) });

  const saveClass = async (e: FormEvent) => {
    e.preventDefault();
    if (!cls.name.trim() || !cls.charge) { setMsg({ ok: false, text: t('wbNeedClass', lang) }); return; }
    try { await addBedClass({ name: cls.name.trim(), chargeItemId: cls.charge }); setCls({ name: '', charge: '' }); done('wbClassAdded', { name: cls.name.trim() }); } catch (x) { fail(x); }
  };
  const saveWard = async (e: FormEvent) => {
    e.preventDefault();
    if (!ward.name.trim()) { setMsg({ ok: false, text: t('wbNeedWard', lang) }); return; }
    try { await addWard({ name: ward.name.trim(), floor: ward.floor.trim() || undefined, kind: ward.kind }); setWard({ name: '', floor: '', kind: 'GENERAL' }); done('wbWardAdded', { name: ward.name.trim() }); } catch (x) { fail(x); }
  };
  const saveBeds = async (e: FormEvent) => {
    e.preventDefault();
    const codes = parseBedCodes(beds.codes);
    if (!beds.ward || !beds.cls || !codes) { setMsg({ ok: false, text: t('wbNeedBeds', lang) }); return; }
    try { await addBeds(beds.ward, { bedClassId: beds.cls, codes }); setBeds({ ...beds, codes: '' }); done('wbBedsAdded', { n: codes.length }); } catch (x) { fail(x); }
  };
  const wards = board?.wards.filter((w) => w.active) ?? [];

  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('wbSetup', lang)}</h2>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}

      <h3 className="plain">{t('wbClasses', lang)}</h3>
      {classes.length > 0 && <ul className="note-versions">{classes.map((c) => <li key={c.id}>{c.name} · ₹{c.dailyRate}/{t('wbDay', lang)} <span className="muted">({c.chargeName})</span></li>)}</ul>}
      {rooms.length === 0 ? <p className="muted">{t('wbNoRoomCharges', lang)}</p> : (
        <form className="stack lab-form" noValidate onSubmit={(e) => void saveClass(e)} aria-label={t('wbAddClass', lang)}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-cn`}>{t('wbClassName', lang)}</label><input id={`${id}-cn`} maxLength={60} value={cls.name} onChange={(e) => setCls({ ...cls, name: e.target.value })} /></div>
            <div className="field"><label htmlFor={`${id}-cc`}>{t('wbRate', lang)}</label>
              <select id={`${id}-cc`} value={cls.charge} onChange={(e) => setCls({ ...cls, charge: e.target.value })}>
                <option value="">{t('wbChoose', lang)}</option>{rooms.map((r) => <option key={r.id} value={r.id}>{r.name} · ₹{r.price}</option>)}</select></div>
          </div>
          <div className="actions"><button type="submit" className="btn">{t('wbAddClass', lang)}</button></div>
        </form>
      )}

      <h3 className="plain">{t('wbWards', lang)}</h3>
      <form className="stack lab-form" noValidate onSubmit={(e) => void saveWard(e)} aria-label={t('wbAddWard', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-wn`}>{t('wbWardName', lang)}</label><input id={`${id}-wn`} maxLength={60} value={ward.name} onChange={(e) => setWard({ ...ward, name: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-wf`}>{t('wbFloor', lang)}</label><input id={`${id}-wf`} maxLength={30} value={ward.floor} onChange={(e) => setWard({ ...ward, floor: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-wk`}>{t('wbKind', lang)}</label>
            <select id={`${id}-wk`} value={ward.kind} onChange={(e) => setWard({ ...ward, kind: e.target.value as WardKind })}>{KINDS.map((k) => <option key={k} value={k}>{t(KIND_KEY[k], lang)}</option>)}</select></div>
        </div>
        <div className="actions"><button type="submit" className="btn">{t('wbAddWard', lang)}</button></div>
      </form>

      {wards.length > 0 && classes.length > 0 && (
        <form className="stack lab-form" noValidate onSubmit={(e) => void saveBeds(e)} aria-label={t('wbAddBeds', lang)}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-bw`}>{t('wbWard', lang)}</label>
              <select id={`${id}-bw`} value={beds.ward} onChange={(e) => setBeds({ ...beds, ward: e.target.value })}>
                <option value="">{t('wbChoose', lang)}</option>{wards.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-bc`}>{t('wbClass', lang)}</label>
              <select id={`${id}-bc`} value={beds.cls} onChange={(e) => setBeds({ ...beds, cls: e.target.value })}>
                <option value="">{t('wbChoose', lang)}</option>{classes.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</select></div>
            <div className="field"><label htmlFor={`${id}-bn`}>{t('wbCodes', lang)}</label>
              <input id={`${id}-bn`} value={beds.codes} placeholder="B1-B10" aria-describedby={`${id}-bh`} onChange={(e) => setBeds({ ...beds, codes: e.target.value })} />
              <span id={`${id}-bh`} className="muted">{t('wbCodesHint', lang)}</span></div>
          </div>
          <div className="actions"><button type="submit" className="btn">{t('wbAddBeds', lang)}</button></div>
        </form>
      )}
    </section>
  );
}
