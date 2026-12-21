// DEV-025 Doctor schedules: the day's OPD sessions at the branch (everyone with SCHEDULE_READ), and for
// SCHEDULE_MANAGE the doctors, their weekly timetable, leave and one-day changes. Rules: schedules.ts; the server
// checks everything again (handbook 9h, 10.1 point 12).
import { useCallback, useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import {
  addDoctor, addExtraSession, addLeave, addScheduleRule, cancelSession, changeScheduleRule, changeSessionHours, endScheduleRule,
  listDepartments, listDoctors, listScheduleExceptions, listScheduleRules, listSessions, undoScheduleException, updateDoctor,
  type Doctor, type Rule, type ScheduleException, type Session,
} from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';
import {
  addDays, datePart, datesError, hhmm, hoursError, longDate, optionalInt, scheduleProblem, shortDate, timeRange, todayIst, toTime,
  weekdayName, WEEKDAYS,
} from './schedules';

export interface BranchOption { id: string; name: string }

type View = { kind: 'day' } | { kind: 'doctors' } | { kind: 'doctor'; id: string };

export function Schedules({ lang, permissions, branches, branchId }: {
  lang: Lang; permissions: readonly string[]; branches: readonly BranchOption[]; branchId: string | null;
}) {
  const canManage = permissions.includes('SCHEDULE_MANAGE');
  const [view, setView] = useState<View>({ kind: 'day' });
  const [date, setDate] = useState(todayIst());
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => { if (view.kind === 'doctor') heading.current?.focus(); }, [view]);

  return (
    <section aria-labelledby="sched-h">
      <div className="row-between">
        <h2 id="sched-h">{t(view.kind === 'day' ? 'sessionsOn' : 'doctors', lang)}</h2>
        <div className="actions" role="group" aria-label={t('schedules', lang)}>
          <button type="button" className="btn" aria-pressed={view.kind === 'day'} onClick={() => setView({ kind: 'day' })}>{t('sessionsOn', lang)}</button>
          <button type="button" className="btn" aria-pressed={view.kind !== 'day'} onClick={() => setView({ kind: 'doctors' })}>{t('doctors', lang)}</button>
        </div>
      </div>
      {view.kind === 'day' && (
        <DayView lang={lang} date={date} setDate={setDate} canManage={canManage} branches={branches} branchId={branchId}
          onDoctor={(id) => setView({ kind: 'doctor', id })} />
      )}
      {view.kind === 'doctors' && <DoctorsView lang={lang} canManage={canManage} onOpen={(id) => setView({ kind: 'doctor', id })} />}
      {view.kind === 'doctor' && (
        <DoctorView key={view.id} lang={lang} id={view.id} canManage={canManage} branches={branches} branchId={branchId}
          headingRef={heading} onBack={() => setView({ kind: 'doctors' })} />
      )}
    </section>
  );
}

// ------------------------------------------------------------------ shared bits

function useLoad<T>(load: () => Promise<T>, deps: unknown[], lang: Lang) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    let live = true;
    setError(null);
    load().then((d) => { if (live) setData(d); }).catch((e) => { if (live) setError(scheduleProblem(e, lang)); });
    return () => { live = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, tick, lang]);
  return { data, error, reload: useCallback(() => setTick((x) => x + 1), []) };
}

function Field({ label, value, onChange, type = 'text', hint, required, lang, inputMode, min, max }: {
  label: string; value: string; onChange: (v: string) => void; type?: string; hint?: string; required?: boolean; lang: Lang;
  inputMode?: 'numeric'; min?: string; max?: string;
}) {
  const id = useId();
  return (
    <div className="field">
      <label htmlFor={id}>{label}{required && <span className="req"> ({t('required', lang)})</span>}</label>
      <input id={id} type={type} value={value} onChange={(e) => onChange(e.target.value)} inputMode={inputMode} min={min} max={max}
        aria-required={required || undefined} aria-describedby={hint ? `${id}-hint` : undefined} />
      {hint && <p id={`${id}-hint`} className="hint">{hint}</p>}
    </div>
  );
}

function Select({ label, value, onChange, children }: { label: string; value: string; onChange: (v: string) => void; children: ReactNode }) {
  const id = useId();
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <select id={id} value={value} onChange={(e) => onChange(e.target.value)}>{children}</select>
    </div>
  );
}

/** A small form with an error line and Save / Cancel; run() returns the notice to show, or throws. */
function MiniForm({ lang, label, submit, onCancel, onDone, check, children }: {
  lang: Lang; label: string; submit: () => Promise<string>; onCancel: () => void; onDone: (notice: string) => void;
  check?: () => Key | null; children: ReactNode;
}) {
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async (e: FormEvent) => {
    e.preventDefault();
    const problem = check?.();
    if (problem) { setError(t(problem, lang)); return; }
    setBusy(true); setError(null);
    try { onDone(await submit()); } catch (err) { setError(scheduleProblem(err, lang)); setBusy(false); }
  };
  return (
    <form className="form panel" onSubmit={run} noValidate aria-label={label}>
      {children}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button className="btn primary" type="submit" disabled={busy}>{t(busy ? 'saving' : 'save', lang)}</button>
        <button className="btn ghost" type="button" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

function BranchSelect({ lang, branches, value, onChange, every }: {
  lang: Lang; branches: readonly BranchOption[]; value: string; onChange: (v: string) => void; every?: boolean;
}) {
  return (
    <Select label={every ? t('leaveWhere', lang) : t('branch', lang)} value={value} onChange={onChange}>
      {every && <option value="">{t('everyBranch', lang)}</option>}
      {branches.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
    </Select>
  );
}

// ------------------------------------------------------------------ the day's sessions

function DayView({ lang, date, setDate, canManage, branches, branchId, onDoctor }: {
  lang: Lang; date: string; setDate: (d: string) => void; canManage: boolean; branches: readonly BranchOption[];
  branchId: string | null; onDoctor: (id: string) => void;
}) {
  const [all, setAll] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const { data, error, reload } = useLoad(
    () => listSessions({ from: date, days: 1, allBranches: all }).then((r) => r.data as Session[]), [date, all, branchId], lang);
  const done = (n: string) => { setNotice(n); reload(); };
  const today = todayIst();

  return (
    <>
      <div className="row-between">
        <p className="day-title"><strong>{longDate(date, lang)}</strong></p>
        <div className="actions">
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, -1))}>{t('prevDay', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(today)} disabled={date === today}>{t('today', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, 1))}>{t('nextDay', lang)}</button>
        </div>
      </div>
      <div className="row-between">
        <Field label={t('date', lang)} type="date" value={date} onChange={(v) => v && setDate(v)} lang={lang} />
        {branches.length > 1 && (
          <label className="choice"><input type="checkbox" checked={all} onChange={(e) => setAll(e.target.checked)} /> {t('allBranches', lang)}</label>
        )}
      </div>
      {notice && <p role="status" className="success">{notice}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {!data && !error && <p role="status" className="muted">{t('loading', lang)}</p>}
      {data && data.length === 0 && <p className="muted">{t('noSessions', lang)}</p>}
      {data && data.length > 0 && (
        <ul className="results" aria-label={t('sessionsOn', lang)}>
          {data.map((s) => (
            <SessionRow key={s.key} lang={lang} s={s} showBranch={all} canManage={canManage && date >= today}
              onDoctor={onDoctor} onDone={done} />
          ))}
        </ul>
      )}
    </>
  );
}

function SessionRow({ lang, s, showBranch, canManage, onDoctor, onDone }: {
  lang: Lang; s: Session; showBranch: boolean; canManage: boolean; onDoctor: (id: string) => void; onDone: (n: string) => void;
}) {
  const [mode, setMode] = useState<'none' | 'slots' | 'cancel' | 'change' | 'undo'>('none');
  const [reason, setReason] = useState('');
  const [hours, setHours] = useState({ start: hhmm(s.start), end: hhmm(s.end), slotMinutes: String(s.slotMinutes) });
  const open = s.status === 'OPEN';
  const range = timeRange(s.start, s.end, lang, datePart(s.end), datePart(s.start));
  const label = `${range} ${s.doctorName}`;
  return (
    <li className="stack">
      <div className="row-between">
        <div>
          <strong className="mono">{range}</strong> · <strong>{s.doctorName}</strong> <span className="muted">{s.specialty}</span>
          {!open && <span className="pill warn">{t(`status${s.status}` as Key, lang)}</span>}
          {s.changed && <span className="pill warn">{t('tagChangedHours', lang)}</span>}
          {s.extra && <span className="pill">{t('tagExtra', lang)}</span>}
          <div className="muted small">
            {[showBranch ? s.facilityName : '', s.room ?? '',
              open ? `${s.slots.length} ${t('slotsOf', lang)} ${s.slotMinutes} ${t('minutesShort', lang)}` : '',
              s.maxPatients ? `${t('maxPatients', lang)}: ${s.maxPatients}` : ''].filter(Boolean).join(' · ')}
          </div>
          {s.reason && <div className="small">{s.reason}</div>}
        </div>
        <div className="actions">
          {open && (
            <button type="button" className="btn ghost" aria-expanded={mode === 'slots'} onClick={() => setMode(mode === 'slots' ? 'none' : 'slots')}>
              {t(mode === 'slots' ? 'hideSlots' : 'showSlots', lang)}<span className="sr-only"> {label}</span>
            </button>
          )}
          <button type="button" className="btn ghost" onClick={() => onDoctor(s.doctorId)}>{t('openDoctor', lang)}<span className="sr-only"> {s.doctorName}</span></button>
          {canManage && open && s.ruleId && !s.changed && mode === 'none' && (
            <>
              <button type="button" className="btn" onClick={() => setMode('cancel')}>{t('cancelSessionDay', lang)}<span className="sr-only"> {label}</span></button>
              <button type="button" className="btn" onClick={() => setMode('change')}>{t('changeHoursDay', lang)}<span className="sr-only"> {label}</span></button>
            </>
          )}
          {canManage && s.exceptionId && s.status !== 'ON_LEAVE' && mode === 'none' && (
            <button type="button" className="btn" onClick={() => setMode('undo')}>{t('undo', lang)}<span className="sr-only"> {label}</span></button>
          )}
        </div>
      </div>
      {mode === 'slots' && (
        <ul className="slots" aria-label={`${t('showSlots', lang)} ${label}`}>
          {s.slots.map((x) => <li key={x} className="mono">{hhmm(x)}</li>)}
        </ul>
      )}
      {mode === 'cancel' && (
        <MiniForm lang={lang} label={t('cancelSessionDay', lang)} onCancel={() => setMode('none')} onDone={onDone}
          check={() => (reason.trim() ? null : 'errReason')}
          submit={async () => { await cancelSession({ ruleId: s.ruleId!, date: s.date, reason: reason.trim() }); return t('saved', lang); }}>
          <Field label={t('reason', lang)} value={reason} onChange={setReason} required lang={lang} />
        </MiniForm>
      )}
      {mode === 'change' && (
        <MiniForm lang={lang} label={t('changeHoursDay', lang)} onCancel={() => setMode('none')} onDone={onDone}
          check={() => hoursError(hours) ?? (reason.trim() ? null : 'errReason')}
          submit={async () => {
            await changeSessionHours({ ruleId: s.ruleId!, date: s.date, start: toTime(hours.start), end: toTime(hours.end),
              slotMinutes: optionalInt(hours.slotMinutes), reason: reason.trim() });
            return t('saved', lang);
          }}>
          <HoursFields lang={lang} hours={hours} setHours={setHours} />
          <Field label={t('reason', lang)} value={reason} onChange={setReason} required lang={lang} />
        </MiniForm>
      )}
      {mode === 'undo' && (
        <MiniForm lang={lang} label={t('undo', lang)} onCancel={() => setMode('none')} onDone={onDone}
          check={() => (reason.trim() ? null : 'errReason')}
          submit={async () => { await undoScheduleException(s.exceptionId!, { reason: reason.trim() }); return t('saved', lang); }}>
          <Field label={t('undoReason', lang)} value={reason} onChange={setReason} required lang={lang} />
        </MiniForm>
      )}
    </li>
  );
}

function HoursFields({ lang, hours, setHours }: {
  lang: Lang; hours: { start: string; end: string; slotMinutes: string }; setHours: (h: { start: string; end: string; slotMinutes: string }) => void;
}) {
  return (
    <>
      <Field label={t('startTime', lang)} type="time" value={hours.start} onChange={(v) => setHours({ ...hours, start: v })} required lang={lang} />
      <Field label={t('endTime', lang)} type="time" value={hours.end} onChange={(v) => setHours({ ...hours, end: v })} required lang={lang}
        hint={t('endTimeHint', lang)} />
      <Field label={t('slotMinutes', lang)} value={hours.slotMinutes} onChange={(v) => setHours({ ...hours, slotMinutes: v })}
        inputMode="numeric" lang={lang} />
    </>
  );
}

// ------------------------------------------------------------------ doctors

function DoctorsView({ lang, canManage, onOpen }: { lang: Lang; canManage: boolean; onOpen: (id: string) => void }) {
  const [adding, setAdding] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [f, setF] = useState({ fullName: '', specialty: '', qualification: '', registrationNumber: '', slotMinutes: '10', departmentId: '' });
  const { data, error, reload } = useLoad(() => listDoctors({ includeInactive: canManage }).then((r) => r.data as Doctor[]), [canManage], lang);
  return (
    <>
      {notice && <p role="status" className="success">{notice}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {data && data.length === 0 && <p className="muted">{t('noDoctors', lang)}</p>}
      {data && data.length > 0 && (
        <ul className="results" aria-label={t('doctors', lang)}>
          {data.map((d) => (
            <li key={d.id}>
              <div>
                <strong>{d.fullName}</strong> <span className="muted">{d.specialty}</span>
                {!d.active && <span className="pill warn">{t('inactive', lang)}</span>}
                <div className="muted small">{[d.qualification, d.registrationNumber, `${d.slotMinutes} ${t('minutesShort', lang)}`].filter(Boolean).join(' · ')}</div>
              </div>
              <button type="button" className="btn" onClick={() => onOpen(d.id)}>{t('openDoctor', lang)}<span className="sr-only"> {d.fullName}</span></button>
            </li>
          ))}
        </ul>
      )}
      {canManage && !adding && <button type="button" className="btn primary" onClick={() => setAdding(true)}>{t('addDoctor', lang)}</button>}
      {canManage && adding && (
        <MiniForm lang={lang} label={t('addDoctor', lang)} onCancel={() => setAdding(false)}
          onDone={(n) => { setNotice(n); setAdding(false); setF({ ...f, fullName: '', registrationNumber: '' }); reload(); }}
          check={() => (!f.fullName.trim() || !f.specialty.trim() ? 'errDoctorFields'
            : hoursError({ start: '10:00', end: '11:00', slotMinutes: f.slotMinutes }))}
          submit={async () => {
            await addDoctor({ fullName: f.fullName.trim(), specialty: f.specialty.trim(), qualification: f.qualification.trim() || undefined,
              registrationNumber: f.registrationNumber.trim() || undefined, slotMinutes: optionalInt(f.slotMinutes),
              ...(f.departmentId ? { departmentId: f.departmentId } : {}) });
            return t('doctorAdded', lang);
          }}>
          <Field label={t('doctorName', lang)} value={f.fullName} onChange={(v) => setF({ ...f, fullName: v })} required lang={lang} />
          <Field label={t('specialty', lang)} value={f.specialty} onChange={(v) => setF({ ...f, specialty: v })} required lang={lang} />
          <Field label={t('qualification', lang)} value={f.qualification} onChange={(v) => setF({ ...f, qualification: v })} lang={lang} />
          <Field label={t('registrationNumber', lang)} value={f.registrationNumber} onChange={(v) => setF({ ...f, registrationNumber: v })} lang={lang} />
          <Field label={t('slotMinutes', lang)} value={f.slotMinutes} onChange={(v) => setF({ ...f, slotMinutes: v })} inputMode="numeric" lang={lang} />
          <DepartmentSelect lang={lang} value={f.departmentId} onChange={(v) => setF({ ...f, departmentId: v })} />
        </MiniForm>
      )}
    </>
  );
}

function DoctorView({ lang, id, canManage, branches, branchId, headingRef, onBack }: {
  lang: Lang; id: string; canManage: boolean; branches: readonly BranchOption[]; branchId: string | null;
  headingRef: React.RefObject<HTMLHeadingElement | null>; onBack: () => void;
}) {
  const today = todayIst();
  const [notice, setNotice] = useState<string | null>(null);
  const [form, setForm] = useState<'none' | 'edit' | 'rule' | 'leave' | 'extra'>('none');
  const doctors = useLoad(() => listDoctors({ includeInactive: true }).then((r) => r.data as Doctor[]), [id], lang);
  const rules = useLoad(() => listScheduleRules(id).then((r) => r.data as Rule[]), [id], lang);
  const exceptions = useLoad(() => listScheduleExceptions(id, { from: today, to: addDays(today, 90) }).then((r) => r.data as ScheduleException[]), [id], lang);
  const d = doctors.data?.find((x) => x.id === id);
  const done = (n: string) => { setNotice(n); setForm('none'); doctors.reload(); rules.reload(); exceptions.reload(); };
  const branchName = (b?: string) => branches.find((x) => x.id === b)?.name ?? '';
  const defaultBranch = branchId ?? branches[0]?.id ?? '';

  return (
    <>
      <div className="row-between">
        <h3 ref={headingRef} tabIndex={-1} className="plain">{d ? `${d.fullName} · ${d.specialty}` : t('loading', lang)}</h3>
        <button type="button" className="btn ghost" onClick={onBack}>{t('doctors', lang)}</button>
      </div>
      {notice && <p role="status" className="success">{notice}</p>}
      {(doctors.error || rules.error || exceptions.error) && <p role="alert" className="notice">{doctors.error ?? rules.error ?? exceptions.error}</p>}
      {d && (
        <p className="muted">
          {[d.qualification, d.registrationNumber, `${t('slotMinutes', lang)}: ${d.slotMinutes}`].filter(Boolean).join(' · ')}
          {!d.active && <span className="pill warn">{t('inactive', lang)}</span>}
        </p>
      )}
      {canManage && d && form === 'none' && (
        <div className="actions">
          <button type="button" className="btn" onClick={() => setForm('edit')}>{t('edit', lang)}</button>
          {d.active && <button type="button" className="btn" onClick={() => setForm('rule')}>{t('addWeekly', lang)}</button>}
          <button type="button" className="btn" onClick={() => setForm('leave')}>{t('addLeave', lang)}</button>
          {d.active && <button type="button" className="btn" onClick={() => setForm('extra')}>{t('addExtra', lang)}</button>}
        </div>
      )}
      {d && form === 'edit' && <EditDoctor lang={lang} d={d} onCancel={() => setForm('none')} onDone={done} />}
      {d && form === 'rule' && (
        <AddRule lang={lang} d={d} branches={branches} defaultBranch={defaultBranch} onCancel={() => setForm('none')} onDone={done} />
      )}
      {d && form === 'leave' && <AddLeave lang={lang} d={d} branches={branches} onCancel={() => setForm('none')} onDone={done} />}
      {d && form === 'extra' && (
        <AddExtra lang={lang} d={d} branches={branches} defaultBranch={defaultBranch} onCancel={() => setForm('none')} onDone={done} />
      )}

      <section className="panel" aria-labelledby="weekly-h">
        <h3 id="weekly-h" className="plain">{t('weeklyTimetable', lang)}</h3>
        {rules.data && rules.data.length === 0 && <p className="muted">{t('noTimetable', lang)}</p>}
        {rules.data && rules.data.length > 0 && (
          <ul className="results">
            {rules.data.map((r) => (
              <RuleRow key={r.id} lang={lang} r={r} canManage={canManage && r.current} onDone={done} branchName={branchName(r.facilityId) || r.facilityName} />
            ))}
          </ul>
        )}
      </section>

      <section className="panel" aria-labelledby="exc-h">
        <h3 id="exc-h" className="plain">{t('leaveAndChanges', lang)}</h3>
        {exceptions.data && exceptions.data.length === 0 && <p className="muted">{t('noExceptions', lang)}</p>}
        {exceptions.data && exceptions.data.length > 0 && (
          <ul className="results">
            {exceptions.data.map((e) => <ExceptionRow key={e.id} lang={lang} e={e} canManage={canManage} onDone={done} />)}
          </ul>
        )}
      </section>
    </>
  );
}

function EditDoctor({ lang, d, onCancel, onDone }: { lang: Lang; d: Doctor; onCancel: () => void; onDone: (n: string) => void }) {
  const [f, setF] = useState({ fullName: d.fullName, specialty: d.specialty, qualification: d.qualification ?? '',
    registrationNumber: d.registrationNumber ?? '', slotMinutes: String(d.slotMinutes), active: d.active, departmentId: d.departmentId ?? '' });
  return (
    <MiniForm lang={lang} label={t('edit', lang)} onCancel={onCancel} onDone={onDone}
      check={() => (!f.fullName.trim() || !f.specialty.trim() ? 'errDoctorFields'
        : hoursError({ start: '10:00', end: '11:00', slotMinutes: f.slotMinutes }) ?? (f.slotMinutes ? null : 'errSlotMinutes'))}
      submit={async () => {
        await updateDoctor(d.id, { fullName: f.fullName.trim(), specialty: f.specialty.trim(), qualification: f.qualification.trim() || undefined,
          registrationNumber: f.registrationNumber.trim() || undefined, slotMinutes: Number(f.slotMinutes), active: f.active, version: d.version,
          ...(f.departmentId ? { departmentId: f.departmentId } : {}) });
        return t('saved', lang);
      }}>
      <Field label={t('doctorName', lang)} value={f.fullName} onChange={(v) => setF({ ...f, fullName: v })} required lang={lang} />
      <Field label={t('specialty', lang)} value={f.specialty} onChange={(v) => setF({ ...f, specialty: v })} required lang={lang} />
      <Field label={t('qualification', lang)} value={f.qualification} onChange={(v) => setF({ ...f, qualification: v })} lang={lang} />
      <Field label={t('registrationNumber', lang)} value={f.registrationNumber} onChange={(v) => setF({ ...f, registrationNumber: v })} lang={lang} />
      <Field label={t('slotMinutes', lang)} value={f.slotMinutes} onChange={(v) => setF({ ...f, slotMinutes: v })} inputMode="numeric" lang={lang} />
      <DepartmentSelect lang={lang} value={f.departmentId} onChange={(v) => setF({ ...f, departmentId: v })} />
      <label className="choice"><input type="checkbox" checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} /> {t('activeDoctor', lang)}</label>
    </MiniForm>
  );
}

/** DEV-020: the doctor's department, when the hospital has departments (Set up → Departments). */
function DepartmentSelect({ lang, value, onChange }: { lang: Lang; value: string; onChange: (v: string) => void }) {
  const [list, setList] = useState<{ id: string; name: string; active: boolean }[]>([]);
  const id = useId();
  useEffect(() => { listDepartments().then((r) => setList(r.data as { id: string; name: string; active: boolean }[])).catch(() => setList([])); }, []);
  if (list.length === 0) return null;
  return (
    <div className="field">
      <label htmlFor={id}>{t('stDepartment', lang)}</label>
      <select id={id} value={value} onChange={(e) => onChange(e.target.value)}>
        <option value="">{t('stNoDepartment', lang)}</option>
        {list.filter((d) => d.active || d.id === value).map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
      </select>
    </div>
  );
}

function AddRule({ lang, d, branches, defaultBranch, onCancel, onDone }: {
  lang: Lang; d: Doctor; branches: readonly BranchOption[]; defaultBranch: string; onCancel: () => void; onDone: (n: string) => void;
}) {
  const [weekday, setWeekday] = useState('1');
  const [branch, setBranch] = useState(defaultBranch);
  const [hours, setHours] = useState({ start: '10:00', end: '13:00', slotMinutes: String(d.slotMinutes) });
  const [room, setRoom] = useState('');
  const [max, setMax] = useState('');
  const [from, setFrom] = useState(todayIst());
  return (
    <MiniForm lang={lang} label={t('addWeekly', lang)} onCancel={onCancel} onDone={onDone} check={() => hoursError(hours)}
      submit={async () => {
        await addScheduleRule({ doctorId: d.id, facilityId: branch, weekday: Number(weekday), start: toTime(hours.start), end: toTime(hours.end),
          slotMinutes: optionalInt(hours.slotMinutes), maxPatients: optionalInt(max), room: room.trim() || undefined, validFrom: from });
        return t('saved', lang);
      }}>
      <Select label={t('weekday', lang)} value={weekday} onChange={setWeekday}>
        {WEEKDAYS.map((w) => <option key={w} value={w}>{weekdayName(w, lang)}</option>)}
      </Select>
      <BranchSelect lang={lang} branches={branches} value={branch} onChange={setBranch} />
      <HoursFields lang={lang} hours={hours} setHours={setHours} />
      <Field label={t('room', lang)} value={room} onChange={setRoom} lang={lang} />
      <Field label={t('maxPatients', lang)} value={max} onChange={setMax} inputMode="numeric" lang={lang} />
      <Field label={t('fromDate', lang)} type="date" value={from} onChange={setFrom} min={todayIst()} lang={lang} />
    </MiniForm>
  );
}

function RuleRow({ lang, r, canManage, onDone, branchName }: {
  lang: Lang; r: Rule; canManage: boolean; onDone: (n: string) => void; branchName: string;
}) {
  const [mode, setMode] = useState<'none' | 'change' | 'end'>('none');
  const [hours, setHours] = useState({ start: hhmm(r.start), end: hhmm(r.end), slotMinutes: String(r.slotMinutes) });
  const [from, setFrom] = useState(addDays(todayIst(), 1));
  const label = `${weekdayName(r.weekday, lang)} ${timeRange(r.start, r.end, lang)}`;
  return (
    <li className="stack">
      <div className="row-between">
        <div>
          <strong>{weekdayName(r.weekday, lang)}</strong> <span className="mono">{timeRange(r.start, r.end, lang)}</span> · {branchName}
          {!r.current && <span className="pill">{t('ended', lang)}</span>}
          <div className="muted small">
            {[r.room, `${r.slotMinutes} ${t('minutesShort', lang)}`, r.maxPatients ? `${t('maxPatients', lang)}: ${r.maxPatients}` : '',
              `${t('fromDate', lang)} ${shortDate(r.validFrom, lang)}${r.validTo ? ` ${t('validUntil', lang)} ${shortDate(r.validTo, lang)}` : ''}`]
              .filter(Boolean).join(' · ')}
          </div>
        </div>
        {canManage && mode === 'none' && (
          <div className="actions">
            <button type="button" className="btn" onClick={() => setMode('change')}>{t('changeHoursFrom', lang)}<span className="sr-only"> {label}</span></button>
            <button type="button" className="btn ghost" onClick={() => setMode('end')}>{t('stopFrom', lang)}<span className="sr-only"> {label}</span></button>
          </div>
        )}
      </div>
      {mode === 'change' && (
        <MiniForm lang={lang} label={t('changeHoursFrom', lang)} onCancel={() => setMode('none')} onDone={onDone}
          check={() => hoursError(hours) ?? (hours.slotMinutes ? null : 'errSlotMinutes')}
          submit={async () => {
            await changeScheduleRule(r.id, { start: toTime(hours.start), end: toTime(hours.end), slotMinutes: Number(hours.slotMinutes),
              maxPatients: r.maxPatients, room: r.room, fromDate: from });
            return t('saved', lang);
          }}>
          <HoursFields lang={lang} hours={hours} setHours={setHours} />
          <Field label={t('fromDate', lang)} type="date" value={from} onChange={setFrom} min={todayIst()} lang={lang} />
        </MiniForm>
      )}
      {mode === 'end' && (
        <MiniForm lang={lang} label={t('stopFrom', lang)} onCancel={() => setMode('none')} onDone={onDone}
          submit={async () => { await endScheduleRule(r.id, { fromDate: from }); return t('saved', lang); }}>
          <Field label={t('firstDayOff', lang)} type="date" value={from} onChange={setFrom} min={todayIst()} lang={lang} />
        </MiniForm>
      )}
    </li>
  );
}

function AddLeave({ lang, d, branches, onCancel, onDone }: {
  lang: Lang; d: Doctor; branches: readonly BranchOption[]; onCancel: () => void; onDone: (n: string) => void;
}) {
  const [from, setFrom] = useState(todayIst());
  const [to, setTo] = useState(todayIst());
  const [where, setWhere] = useState('');
  const [reason, setReason] = useState('');
  return (
    <MiniForm lang={lang} label={t('addLeave', lang)} onCancel={onCancel} onDone={onDone}
      check={() => datesError(from, to) ?? (reason.trim() ? null : 'errReason')}
      submit={async () => {
        const r = await addLeave(d.id, { fromDate: from, toDate: to, facilityId: where || undefined, reason: reason.trim() });
        return `${t('saved', lang)} ${t('sessionsAffectedPre', lang)} ${(r.data as ScheduleException).sessionsAffected ?? 0}`;
      }}>
      <Field label={t('fromDate', lang)} type="date" value={from} onChange={setFrom} min={todayIst()} required lang={lang} />
      <Field label={t('toDate', lang)} type="date" value={to} onChange={setTo} min={from} required lang={lang} />
      {branches.length > 1 && <BranchSelect lang={lang} branches={branches} value={where} onChange={setWhere} every />}
      <Field label={t('reason', lang)} value={reason} onChange={setReason} required lang={lang} />
    </MiniForm>
  );
}

function AddExtra({ lang, d, branches, defaultBranch, onCancel, onDone }: {
  lang: Lang; d: Doctor; branches: readonly BranchOption[]; defaultBranch: string; onCancel: () => void; onDone: (n: string) => void;
}) {
  const [date, setDate] = useState(todayIst());
  const [branch, setBranch] = useState(defaultBranch);
  const [hours, setHours] = useState({ start: '09:00', end: '10:00', slotMinutes: String(d.slotMinutes) });
  const [reason, setReason] = useState('');
  return (
    <MiniForm lang={lang} label={t('addExtra', lang)} onCancel={onCancel} onDone={onDone}
      check={() => hoursError(hours) ?? (reason.trim() ? null : 'errReason')}
      submit={async () => {
        await addExtraSession({ doctorId: d.id, facilityId: branch, date, start: toTime(hours.start), end: toTime(hours.end),
          slotMinutes: optionalInt(hours.slotMinutes), reason: reason.trim() });
        return t('saved', lang);
      }}>
      <Field label={t('date', lang)} type="date" value={date} onChange={setDate} min={todayIst()} required lang={lang} />
      <BranchSelect lang={lang} branches={branches} value={branch} onChange={setBranch} />
      <HoursFields lang={lang} hours={hours} setHours={setHours} />
      <Field label={t('reason', lang)} value={reason} onChange={setReason} required lang={lang} />
    </MiniForm>
  );
}

function ExceptionRow({ lang, e, canManage, onDone }: { lang: Lang; e: ScheduleException; canManage: boolean; onDone: (n: string) => void }) {
  const [undoing, setUndoing] = useState(false);
  const [reason, setReason] = useState('');
  const dates = e.fromDate === e.toDate ? shortDate(e.fromDate, lang) : `${shortDate(e.fromDate, lang)} – ${shortDate(e.toDate, lang)}`;
  const label = `${t(`kind${e.kind}` as Key, lang)} ${dates}`;
  return (
    <li className="stack">
      <div className="row-between">
        <div>
          <strong>{t(`kind${e.kind}` as Key, lang)}</strong> · {dates}
          {e.start && e.end && <span className="mono"> · {timeRange(e.start, e.end, lang)}</span>}
          {e.undoneAt && <span className="pill">{t('undone', lang)}</span>}
          <div className="muted small">{[e.facilityName ?? (e.kind === 'LEAVE' ? t('everyBranch', lang) : ''), e.reason].filter(Boolean).join(' · ')}</div>
        </div>
        {canManage && !e.undoneAt && !undoing && (
          <button type="button" className="btn" onClick={() => setUndoing(true)}>{t('undo', lang)}<span className="sr-only"> {label}</span></button>
        )}
      </div>
      {undoing && (
        <MiniForm lang={lang} label={t('undo', lang)} onCancel={() => setUndoing(false)} onDone={onDone}
          check={() => (reason.trim() ? null : 'errReason')}
          submit={async () => { await undoScheduleException(e.id, { reason: reason.trim() }); return t('saved', lang); }}>
          <Field label={t('undoReason', lang)} value={reason} onChange={setReason} required lang={lang} />
        </MiniForm>
      )}
    </li>
  );
}
