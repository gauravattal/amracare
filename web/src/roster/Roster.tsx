// DEV-077 the duty roster (/roster, handbook 9bb): a week of duties by person and day (a night shift on the day it
// starts, EC-51), one's own duties and swaps for everyone with ROSTER_VIEW; planning duties, keeping shifts and
// approving swaps for ROSTER_MANAGE.
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import {
  acceptShiftSwap, addDuties, addShift, approveShiftSwap, askShiftSwap, cancelDuty, changeShift, declineShiftSwap, getRoster, listRosterStaff, listShifts,
  listShiftSwaps, rejectShiftSwap, withdrawShiftSwap,
  type Duty, type RosterStaff, type Shift, type ShiftSwap,
} from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { todayIst } from '../schedules/schedules';
import { addDays, dayLabel, dutyText, hoursText, rosterProblem, week, weekStart } from './roster';

type Msg = { ok: boolean; text: string } | null;

export function Roster({ lang, permissions }: { lang: Lang; permissions: readonly string[] }) {
  const manager = permissions.includes('ROSTER_MANAGE');
  const today = todayIst();
  const [monday, setMonday] = useState(weekStart(today));
  const [staff, setStaff] = useState<RosterStaff[]>([]);
  const [shifts, setShifts] = useState<Shift[]>([]);
  const [duties, setDuties] = useState<Duty[]>([]);
  const [swaps, setSwaps] = useState<ShiftSwap[]>([]);
  const [open, setOpen] = useState<Duty | null>(null);
  const [msg, setMsg] = useState<Msg>(null);
  const id = useId();
  const days = week(monday);
  const load = useCallback(async () => {
    try {
      const [a, b, c, d] = await Promise.all([listRosterStaff(), listShifts(), getRoster({ from: monday, to: addDays(monday, 6) }), listShiftSwaps()]);
      setStaff(a.data as RosterStaff[]); setShifts(b.data as Shift[]); setDuties(c.data as Duty[]); setSwaps(d.data as ShiftSwap[]);
    } catch (x) { setMsg({ ok: false, text: rosterProblem(x, lang) }); }
  }, [monday, lang]);
  useEffect(() => { void load(); }, [load]);
  const done = (text: string) => { setMsg({ ok: true, text }); setOpen(null); void load(); };
  const fail = (x: unknown) => setMsg({ ok: false, text: rosterProblem(x, lang) });
  const me = staff.find((s) => s.me);
  const people = staff.filter((s) => manager || s.me || duties.some((d) => d.staffId === s.staffId));
  return (
    <div className="stack">
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <section className="panel stack" aria-labelledby={`${id}-h`}>
        <h2 id={`${id}-h`}>{fill(t('roWeekOf', lang), { date: monday })}</h2>
        <div className="actions" role="group" aria-label={t('roWeek', lang)}>
          <button type="button" className="btn ghost" onClick={() => setMonday(addDays(monday, -7))}>{t('roPrevWeek', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setMonday(weekStart(today))}>{t('roThisWeek', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setMonday(addDays(monday, 7))}>{t('roNextWeek', lang)}</button>
        </div>
        <p className="muted">{t('roLead', lang)}</p>
        {people.length === 0 ? <p className="muted">{t('roNoStaff', lang)}</p> : (
          <div className="table-wrap" tabIndex={0} role="region" aria-label={t('roGrid', lang)}><table className="table" aria-label={t('roGrid', lang)}>
            <thead><tr><th>{t('roPerson', lang)}</th>{days.map((d) => <th key={d} className={d === today ? 'today' : undefined}>{dayLabel(d, lang)}</th>)}</tr></thead>
            <tbody>{people.map((p) => (
              <tr key={p.staffId}><th scope="row">{p.name}{p.me ? ` (${t('roYou', lang)})` : ''}</th>
                {days.map((d) => (
                  <td key={d}>{duties.filter((x) => x.staffId === p.staffId && x.dutyDate === d).map((x) => (
                    <button key={x.id} type="button" className={x.id === open?.id ? 'btn' : 'btn ghost'} aria-pressed={x.id === open?.id}
                      aria-label={fill(t('roDutyOf', lang), { name: p.name, date: d, duty: dutyText(x, lang) })} onClick={() => setOpen(x)}>{dutyText(x, lang)}</button>))}
                  </td>))}
              </tr>))}
            </tbody>
          </table></div>)}
        {open && <DutyPanel key={open.id} lang={lang} duty={open} mine={open.staffId === me?.staffId} manager={manager} staff={staff} duties={duties}
          onDone={done} onFail={fail} onClose={() => setOpen(null)} />}
      </section>
      <Swaps lang={lang} swaps={swaps} onDone={done} onFail={fail} />
      {manager && <PlanDuties lang={lang} staff={staff} shifts={shifts.filter((s) => s.active)} days={days} today={today} onDone={done} onFail={fail} />}
      {manager && <Shifts lang={lang} shifts={shifts} onDone={done} onFail={fail} />}
    </div>
  );
}

function DutyPanel({ lang, duty: d, mine, manager, staff, duties, onDone, onFail, onClose }: {
  lang: Lang; duty: Duty; mine: boolean; manager: boolean; staff: RosterStaff[]; duties: Duty[]; onDone: (t: string) => void; onFail: (x: unknown) => void; onClose: () => void;
}) {
  const [f, setF] = useState({ to: '', toDuty: '', reason: '', cancel: '' });
  const id = useId();
  const started = new Date(d.startsAt).getTime() <= Date.now();
  const theirs = duties.filter((x) => x.staffId === f.to && new Date(x.startsAt).getTime() > Date.now());
  const ask = async (e: FormEvent) => {
    e.preventDefault();
    if (!f.to) return onFail(new Error('roErrColleague'));
    if (f.reason.trim().length < 2) return onFail(new Error('roErrReason'));
    try { await askShiftSwap({ fromDutyId: d.id, toStaffId: f.to, toDutyId: f.toDuty || undefined, reason: f.reason.trim() }); onDone(t('roSwapAsked', lang)); }
    catch (x) { onFail(x); }
  };
  const cancel = async () => {
    if (f.cancel.trim().length < 2) return onFail(new Error('roErrReason'));
    try { await cancelDuty(d.id, { reason: f.cancel.trim() }); onDone(t('roCancelled', lang)); } catch (x) { onFail(x); }
  };
  return (
    <div className="stack calc" role="region" aria-label={fill(t('roDutyTitle', lang), { name: d.staffName, date: d.dutyDate })}>
      <p><strong>{d.staffName}</strong> · {d.dutyDate} · {d.shiftName} · {dutyText(d, lang)} · {hoursText(d.paidMinutes, lang)}{d.unit ? ` · ${d.unit}` : ''}
        {d.source === 'SWAP' ? ` · ${t('roSwapped', lang)}` : ''}</p>
      {d.overnight && <p className="small">{fill(t('roSplit', lang), { parts: d.minutesByDate.map((x) => `${x.date} ${hoursText(x.minutes, lang)}`).join(', ') })}</p>}
      {mine && !started && (
        <form className="stack lab-form" noValidate onSubmit={(e) => void ask(e)} aria-label={t('roAskSwap', lang)}>
          <div className="rx-grid">
            <div className="field"><label htmlFor={`${id}-to`}>{t('roColleague', lang)}</label>
              <select id={`${id}-to`} value={f.to} onChange={(e) => setF({ ...f, to: e.target.value, toDuty: '' })}>
                <option value="">{t('roChoose', lang)}</option>
                {staff.filter((s) => s.staffId !== d.staffId).map((s) => <option key={s.staffId} value={s.staffId}>{s.name}</option>)}
              </select></div>
            <div className="field"><label htmlFor={`${id}-td`}>{t('roInExchange', lang)}</label>
              <select id={`${id}-td`} value={f.toDuty} onChange={(e) => setF({ ...f, toDuty: e.target.value })}>
                <option value="">{t('roTakeIt', lang)}</option>
                {theirs.map((x) => <option key={x.id} value={x.id}>{x.dutyDate} · {dutyText(x, lang)}</option>)}
              </select></div>
            <div className="field"><label htmlFor={`${id}-r`}>{t('roReason', lang)}</label>
              <input id={`${id}-r`} maxLength={200} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></div>
          </div>
          <div className="actions"><button type="submit" className="btn">{t('roAskSwap', lang)}</button></div>
        </form>)}
      {manager && (
        <div className="actions">
          <div className="field inline"><label htmlFor={`${id}-c`}>{t('roCancelWhy', lang)}</label>
            <input id={`${id}-c`} maxLength={200} value={f.cancel} onChange={(e) => setF({ ...f, cancel: e.target.value })} /></div>
          <button type="button" className="btn ghost" onClick={() => void cancel()}>{t('roCancel', lang)}</button>
        </div>)}
      <div className="actions"><button type="button" className="btn ghost" onClick={onClose}>{t('roClose', lang)}</button></div>
    </div>
  );
}

const SWAP_KEY: Record<ShiftSwap['status'], Key> = {
  ASKED: 'roStAsked', ACCEPTED: 'roStAccepted', DECLINED: 'roStDeclined', APPROVED: 'roStApproved', REJECTED: 'roStRejected', WITHDRAWN: 'roStWithdrawn',
};

function Swaps({ lang, swaps, onDone, onFail }: { lang: Lang; swaps: ShiftSwap[]; onDone: (t: string) => void; onFail: (x: unknown) => void }) {
  const id = useId();
  const act = async (f: () => Promise<unknown>, done: Key) => { try { await f(); onDone(t(done, lang)); } catch (x) { onFail(x); } };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('roSwaps', lang)}</h2>
      {swaps.length === 0 ? <p className="muted">{t('roNoSwaps', lang)}</p> : (
        <ul className="note-versions" aria-label={t('roSwaps', lang)}>
          {swaps.map((s) => (
            <li key={s.id}><span><strong>{s.from.staffName}</strong> {s.from.dutyDate} {dutyText(s.from, lang)} → <strong>{s.toStaffName}</strong>
              {s.to ? ` ${fill(t('roForTheirs', lang), { duty: `${s.to.dutyDate} ${dutyText(s.to, lang)}` })}` : ''} · {s.reason} · <span className="pill">{t(SWAP_KEY[s.status], lang)}</span>
              {s.decidedName ? ` · ${s.decidedName}` : ''}{s.decisionNote ? ` — ${s.decisionNote}` : ''}</span>
              {s.canAnswer && <>
                <button type="button" className="btn" onClick={() => void act(() => acceptShiftSwap(s.id), 'roAccepted')}>{fill(t('roAccept', lang), { name: s.from.staffName })}</button>
                <button type="button" className="btn ghost" onClick={() => void act(() => declineShiftSwap(s.id), 'roDeclined')}>{fill(t('roDecline', lang), { name: s.from.staffName })}</button></>}
              {s.canDecide && <>
                <button type="button" className="btn" onClick={() => void act(() => approveShiftSwap(s.id, {}), 'roApproved')}>{fill(t('roApprove', lang), { a: s.from.staffName, b: s.toStaffName })}</button>
                <button type="button" className="btn ghost" onClick={() => void act(() => rejectShiftSwap(s.id, {}), 'roRejected')}>{fill(t('roReject', lang), { a: s.from.staffName, b: s.toStaffName })}</button></>}
              {s.canWithdraw && <button type="button" className="btn ghost" onClick={() => void act(() => withdrawShiftSwap(s.id), 'roWithdrawn')}>{t('roWithdraw', lang)}</button>}
            </li>))}
        </ul>)}
    </section>
  );
}

function PlanDuties({ lang, staff, shifts, days, today, onDone, onFail }: {
  lang: Lang; staff: RosterStaff[]; shifts: Shift[]; days: string[]; today: string; onDone: (t: string) => void; onFail: (x: unknown) => void;
}) {
  const [f, setF] = useState({ staff: '', shift: '', unit: '', picked: [] as string[] });
  const id = useId();
  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (!f.staff || !f.shift || f.picked.length === 0) return onFail(new Error('roErrPlan'));
    try {
      await addDuties({ duties: f.picked.map((d) => ({ staffId: f.staff, dutyDate: d, shiftId: f.shift, unit: f.unit.trim() || undefined })) });
      setF({ ...f, picked: [] });
      onDone(fill(t('roPlanned', lang), { n: String(f.picked.length) }));
    } catch (x) { onFail(x); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('roPlan', lang)}</h2>
      <form className="stack lab-form" noValidate onSubmit={(e) => void save(e)} aria-label={t('roPlan', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-s`}>{t('roPerson', lang)}</label>
            <select id={`${id}-s`} value={f.staff} onChange={(e) => setF({ ...f, staff: e.target.value })}>
              <option value="">{t('roChoose', lang)}</option>{staff.map((s) => <option key={s.staffId} value={s.staffId}>{s.name}</option>)}
            </select></div>
          <div className="field"><label htmlFor={`${id}-sh`}>{t('roShift', lang)}</label>
            <select id={`${id}-sh`} value={f.shift} onChange={(e) => setF({ ...f, shift: e.target.value })}>
              <option value="">{t('roChoose', lang)}</option>
              {shifts.map((s) => <option key={s.id} value={s.id}>{s.code} · {s.name} · {s.startsAt}–{s.endsAt}{s.overnight ? ` ${t('roNextDay', lang)}` : ''}</option>)}
            </select></div>
          <div className="field"><label htmlFor={`${id}-u`}>{t('roUnit', lang)}</label>
            <input id={`${id}-u`} maxLength={60} value={f.unit} onChange={(e) => setF({ ...f, unit: e.target.value })} /></div>
        </div>
        <fieldset><legend>{t('roDays', lang)}</legend>
          {days.map((d) => <label key={d} className="choice"><input type="checkbox" disabled={d < today} checked={f.picked.includes(d)}
            onChange={(e) => setF({ ...f, picked: e.target.checked ? [...f.picked, d] : f.picked.filter((x) => x !== d) })} /> {dayLabel(d, lang)}</label>)}
        </fieldset>
        <div className="actions"><button type="submit" className="btn">{t('roAddDuties', lang)}</button></div>
      </form>
    </section>
  );
}

function Shifts({ lang, shifts, onDone, onFail }: { lang: Lang; shifts: Shift[]; onDone: (t: string) => void; onFail: (x: unknown) => void }) {
  const [f, setF] = useState({ code: '', name: '', start: '07:00', end: '15:00', brk: '30' });
  const id = useId();
  const add = async (e: FormEvent) => {
    e.preventDefault();
    try {
      await addShift({ code: f.code.trim(), name: f.name.trim(), startsAt: f.start, endsAt: f.end, breakMinutes: Number(f.brk) || 0 });
      setF({ ...f, code: '', name: '' }); onDone(t('roShiftAdded', lang));
    } catch (x) { onFail(x); }
  };
  const toggle = async (s: Shift) => {
    try { await changeShift(s.id, { name: s.name, startsAt: s.startsAt, endsAt: s.endsAt, breakMinutes: s.breakMinutes, active: !s.active, version: s.version }); onDone(t('saved', lang)); }
    catch (x) { onFail(x); }
  };
  return (
    <section className="panel stack" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('roShifts', lang)}</h2>
      {shifts.length > 0 && (
        <ul className="note-versions" aria-label={t('roShifts', lang)}>
          {shifts.map((s) => <li key={s.id}><span><strong>{s.code}</strong> · {s.name} · {s.startsAt}–{s.endsAt}{s.overnight ? ` ${t('roNextDay', lang)}` : ''} ·
            {' '}{fill(t('roBreak', lang), { m: String(s.breakMinutes) })} · {hoursText(s.paidMinutes, lang)}{s.active ? '' : ` · ${t('roOff', lang)}`}</span>
            <button type="button" className="btn ghost" onClick={() => void toggle(s)}>{fill(t(s.active ? 'roSwitchOff' : 'roSwitchOn', lang), { code: s.code })}</button></li>)}
        </ul>)}
      <form className="stack lab-form" noValidate onSubmit={(e) => void add(e)} aria-label={t('roAddShift', lang)}>
        <div className="rx-grid">
          <div className="field"><label htmlFor={`${id}-c`}>{t('roCode', lang)}</label><input id={`${id}-c`} maxLength={4} value={f.code} onChange={(e) => setF({ ...f, code: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-n`}>{t('roShiftName', lang)}</label><input id={`${id}-n`} maxLength={60} value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-a`}>{t('roStarts', lang)}</label><input id={`${id}-a`} type="time" value={f.start} onChange={(e) => setF({ ...f, start: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-b`}>{t('roEnds', lang)}</label><input id={`${id}-b`} type="time" value={f.end} onChange={(e) => setF({ ...f, end: e.target.value })} /></div>
          <div className="field"><label htmlFor={`${id}-k`}>{t('roBreakMinutes', lang)}</label><input id={`${id}-k`} inputMode="numeric" value={f.brk} onChange={(e) => setF({ ...f, brk: e.target.value })} /></div>
        </div>
        <p className="small">{t('roOvernightHint', lang)}</p>
        <div className="actions"><button type="submit" className="btn">{t('roAddShift', lang)}</button></div>
      </form>
    </section>
  );
}
