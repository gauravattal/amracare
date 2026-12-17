// DEV-027 OPD queue: pick a day's session (today also shows last night's session if it is still running, EC-16), then
// run its queue: give tokens (emergency to the front, EC-12), call next / undo / call by number, mark a missed turn
// (EC-13), move up or down, remove, restart numbering, doctor late or away (EC-11). Rules: queue.ts; the server
// checks everything again (handbook 9j, 10.1 point 15). The screen follows the server's live stream and also reloads
// every 30 s.
import { useCallback, useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import {
  callNextToken, cancelToken, doctorLate, getQueue, issueToken, jumpToToken, listSessions, moveSessionPatients, moveToken,
  putTokenBack, restartTokenNumbering, skipToken, undoLastCall,
  type PatientSummary, type QueueView, type Session, type Token,
} from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';
import { PatientSearch } from '../reception/Reception';
import { fill } from '../appointments/appointments';
import { addDays, datePart, longDate, timeRange, todayIst } from '../schedules/schedules';
import { istNow, queueProblem, subscribeQueue, tokenNumber, tokenTag } from './queue';

const REFRESH_MS = 30_000;

export function Queue({ lang, branchId }: { lang: Lang; branchId: string | null }) {
  const [date, setDate] = useState(todayIst());
  const [sessions, setSessions] = useState<Session[] | null>(null);
  const [key, setKey] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const today = todayIst();

  useEffect(() => {
    let live = true;
    setSessions(null); setError(null);
    const asks = [listSessions({ from: date, days: 1 })];
    if (date === today) asks.unshift(listSessions({ from: addDays(date, -1), days: 1 }));   // a night clinic still running
    Promise.all(asks)
      .then((rs) => {
        if (!live) return;
        const now = istNow();
        const list = rs.flatMap((r) => r.data as Session[]).filter((s) => datePart(s.start) === date || s.end.slice(0, 16) > now);
        setSessions(list);
        setKey((k) => (k && list.some((s) => s.key === k) ? k : list.find((s) => s.status === 'OPEN')?.key ?? list[0]?.key ?? null));
      })
      .catch((e) => { if (live) setError(queueProblem(e, lang)); });
    return () => { live = false; };
  }, [date, today, lang, branchId]);

  return (
    <section aria-labelledby="queue-h">
      <div className="row-between">
        <h2 id="queue-h">{longDate(date, lang)}</h2>
        <div className="actions">
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, -1))}>{t('prevDay', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(today)} disabled={date === today}>{t('today', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, 1))}>{t('nextDay', lang)}</button>
        </div>
      </div>
      <div className="field date-field">
        <label htmlFor="queue-date">{t('date', lang)}</label>
        <input id="queue-date" type="date" value={date} onChange={(e) => e.target.value && setDate(e.target.value)} />
      </div>
      {error && <p role="alert" className="notice">{error}</p>}
      {sessions && sessions.length === 0 && <p className="muted">{t('noSessions', lang)}</p>}
      {sessions && sessions.length > 0 && (
        <fieldset className="choices sessions">
          <legend>{t('chooseSession', lang)}</legend>
          {sessions.map((s) => (
            <label key={s.key} className="choice session-choice">
              <input type="radio" name="queue-session" checked={key === s.key} onChange={() => setKey(s.key)} />
              <span>
                <span className="mono">{timeRange(s.start, s.end, lang, datePart(s.end), datePart(s.start))}</span> · {s.doctorName}
                {s.status !== 'OPEN' && <span className="pill warn">{t(`status${s.status}` as Key, lang)}</span>}
              </span>
            </label>
          ))}
        </fieldset>
      )}
      {key && <SessionQueue key={key} lang={lang} sessionKey={key} others={(sessions ?? []).filter((s) => s.key !== key)} />}
    </section>
  );
}

// ------------------------------------------------------------------ one session's queue

function SessionQueue({ lang, sessionKey, others }: { lang: Lang; sessionKey: string; others: Session[] }) {
  const [q, setQ] = useState<QueueView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const version = useRef<number>(-1);

  const load = useCallback(() => {
    getQueue({ sessionKey })
      .then((r) => { const v = r.data as QueueView; version.current = v.version; setQ(v); })
      .catch((e) => setError(queueProblem(e, lang)));
  }, [sessionKey, lang]);

  useEffect(() => {
    load();
    const h = setInterval(load, REFRESH_MS);
    const sub = subscribeQueue(sessionKey, (v) => { if (v !== version.current) load(); });
    return () => { clearInterval(h); sub.stop(); };
  }, [load, sessionKey]);

  /** Runs a change; shows the answer's queue, or the reason it was refused (and the fresh queue). */
  const run = async (fn: () => Promise<{ data: unknown }>, done?: (data: unknown) => string | null): Promise<boolean> => {
    setBusy(true); setError(null); setNotice(null);
    try {
      const r = await fn();
      const data = r.data as { version?: number; queue?: QueueView };
      const view = data.queue ?? (typeof data.version === 'number' && 'waiting' in (data as object) ? (data as QueueView) : null);
      if (view) { version.current = view.version; setQ(view); } else load();
      setNotice(done ? done(r.data) : null);
      return true;
    } catch (e) {
      setError(queueProblem(e, lang));
      load();
      return false;
    } finally {
      setBusy(false);
    }
  };

  if (!q) return error ? <p role="alert" className="notice">{error}</p> : <p role="status" className="muted">{t('loading', lang)}</p>;
  const s = q.session;
  const now = q.nowServing;
  const act = { sessionKey, version: q.version };

  return (
    <section className="panel" aria-labelledby="sq-h">
      <div className="row-between">
        <h3 id="sq-h" className="plain">{s.doctorName} · <span className="mono">{timeRange(s.start, s.end, lang, datePart(s.end), datePart(s.start))}</span></h3>
        <p className="muted small">{[s.room, fill(t('nextNumberIs', lang), { n: q.nextNumber }), t('liveUpdates', lang)].filter(Boolean).join(' · ')}</p>
      </div>
      {q.closedReason && <p className="notice" role="note">{t(`qClosed${q.closedReason}` as Key, lang)}</p>}
      {q.movedToDoctor && <p className="notice" role="note">{fill(t('movedBanner', lang), { doctor: q.movedToDoctor })}{q.moveReason ? ` (${q.moveReason})` : ''}</p>}
      {q.lateMinutes != null && !q.movedTo && <p className="notice" role="note">{fill(t('lateBanner', lang), { n: q.lateMinutes })}</p>}
      {notice && <p role="status" className="success">{notice}</p>}
      {error && <p role="alert" className="notice">{error}</p>}

      <div className="now-serving" aria-live="polite">
        <h4>{t('nowServing', lang)}</h4>
        {now ? (
          <p><span className="token-big mono" aria-label={fill(t('tokenNo', lang), { n: now.number })}>{now.number}</span>{' '}
            <strong>{now.patientName}</strong> · {now.patientNumber} <span className="pill">{tokenTag(now, lang)}</span></p>
        ) : <p className="muted">{t('nobodyCalled', lang)}</p>}
        <div className="actions">
          <button type="button" className="btn primary" disabled={busy || (!now && q.waiting.length === 0)}
            onClick={() => void run(() => callNextToken(act))}>{t('callNext', lang)}</button>
          <button type="button" className="btn" disabled={busy} onClick={() => void run(() => undoLastCall(act))}>{t('undoCall', lang)}</button>
          {now && <button type="button" className="btn" disabled={busy} onClick={() => void run(() => skipToken(now.id))}>{t('notHere', lang)}</button>}
        </div>
      </div>

      {q.acceptingTokens && <GiveToken lang={lang} sessionKey={sessionKey} run={run} />}

      <h4 id="wait-h">{t('waitingLine', lang)} ({q.waiting.length})</h4>
      {q.waiting.length === 0 && <p className="muted">{t('waitingEmpty', lang)}</p>}
      <ol className="results" aria-labelledby="wait-h">
        {q.waiting.map((tok, i) => (
          <WaitingRow key={tok.id} lang={lang} tok={tok} first={i === 0} last={i === q.waiting.length - 1} busy={busy}
            onCall={() => void run(() => jumpToToken({ ...act, number: tok.number }))}
            onMove={(direction) => void run(() => moveToken(tok.id, { direction }))}
            onRemove={(reason) => run(() => cancelToken(tok.id, { reason }))} />
        ))}
      </ol>

      {q.skipped.length > 0 && (
        <>
          <h4 id="skip-h">{t('skippedTitle', lang)}</h4>
          <ul className="results" aria-labelledby="skip-h">
            {q.skipped.map((tok) => (
              <li key={tok.id} className="row-between">
                <span><span className="mono">{tok.number}</span> · <strong>{tok.patientName}</strong> · {tok.patientNumber}</span>
                <button type="button" className="btn" disabled={busy} onClick={() => void run(() => putTokenBack(tok.id))}>
                  {t('putBack', lang)}<span className="sr-only"> {fill(t('tokenNo', lang), { n: tok.number })}</span>
                </button>
              </li>
            ))}
          </ul>
        </>
      )}

      <details className="more">
        <summary>{t('moreActions', lang)}</summary>
        <NumberForm lang={lang} label={t('jumpTo', lang)} hint={t('jumpHint', lang)} button={t('jumpButton', lang)} busy={busy}
          submit={(n) => run(() => jumpToToken({ ...act, number: n }))} />
        <NumberForm lang={lang} label={t('restartFrom', lang)} button={t('restartButton', lang)} busy={busy}
          submit={(n) => run(() => restartTokenNumbering({ ...act, from: n }), () => fill(t('nextNumberIs', lang), { n }))} />
        {!q.movedTo && <LateForm lang={lang} busy={busy} submit={(minutes, tell) => run(() => doctorLate({ sessionKey, minutes, tellPatients: tell }),
          (d) => fill(t('lateSaved', lang), { n: (d as { patientsTold: number }).patientsTold }))} />}
        {!q.movedTo && <MoveForm lang={lang} busy={busy} others={others.filter((o) => o.status === 'OPEN' && o.facilityId === s.facilityId && o.date === s.date)}
          submit={(to, reason) => run(() => moveSessionPatients({ sessionKey, toSessionKey: to, reason }), (d) => {
            const m = d as { tokensMoved: number; appointmentsMoved: number; waitlisted: number; patientsTold: number };
            return fill(t('moveDone', lang), { tokens: m.tokensMoved, appts: m.appointmentsMoved, wait: m.waitlisted, told: m.patientsTold });
          })} />}
      </details>

      {q.finished.length > 0 && (
        <details className="more">
          <summary>{t('finishedTitle', lang)} ({q.doneCount} {t('tokDONE', lang).toLowerCase()})</summary>
          <ul className="results" aria-label={t('finishedTitle', lang)}>
            {q.finished.map((tok) => (
              <li key={tok.id}>
                <span className="mono">{tok.number}</span> · {tok.patientName} · <span className="pill">{t(`tok${tok.status}` as Key, lang)}</span>
                {tok.movedToNumber != null && <span className="muted small"> → {fill(t('tokenNo', lang), { n: tok.movedToNumber })}</span>}
                {tok.cancelReason && <span className="muted small"> · {tok.cancelReason}</span>}
              </li>
            ))}
          </ul>
        </details>
      )}
    </section>
  );
}

type Run = (fn: () => Promise<{ data: unknown }>, done?: (data: unknown) => string | null) => Promise<boolean>;

function WaitingRow({ lang, tok, first, last, busy, onCall, onMove, onRemove }: {
  lang: Lang; tok: Token; first: boolean; last: boolean; busy: boolean; onCall: () => void;
  onMove: (d: 'UP' | 'DOWN') => void; onRemove: (reason: string) => Promise<boolean>;
}) {
  const [removing, setRemoving] = useState(false);
  const [reason, setReason] = useState('');
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  const label = fill(t('tokenNo', lang), { n: tok.number });
  return (
    <li className="stack">
      <div className="row-between">
        <span>
          <span className="mono token">{tok.number}</span> <strong>{tok.patientName}</strong> · {tok.patientNumber}
          <span className={`pill${tok.kind === 'EMERGENCY' ? ' warn' : ''}`}>{tokenTag(tok, lang)}</span>
          <span className="muted small"> · {fill(t('aheadCount', lang), { n: tok.ahead ?? 0 })}</span>
        </span>
        <span className="actions">
          <button type="button" className="btn" disabled={busy} onClick={onCall}>{t('callNow', lang)}<span className="sr-only"> {label}</span></button>
          <button type="button" className="btn ghost" disabled={busy || first} onClick={() => onMove('UP')}>{t('moveUp', lang)}<span className="sr-only"> {label}</span></button>
          <button type="button" className="btn ghost" disabled={busy || last} onClick={() => onMove('DOWN')}>{t('moveDown', lang)}<span className="sr-only"> {label}</span></button>
          <button type="button" className="btn ghost" disabled={busy} onClick={() => setRemoving(true)} aria-expanded={removing}>
            {t('removeToken', lang)}<span className="sr-only"> {label}</span></button>
        </span>
      </div>
      {removing && (
        <form className="mini-form" noValidate aria-label={`${t('removeToken', lang)} ${label}`} onSubmit={(e) => {
          e.preventDefault();
          if (!reason.trim()) { setErr(t('errReason', lang)); return; }
          void onRemove(reason.trim()).then((ok) => { if (ok) setRemoving(false); });
        }}>
          <div className="field">
            <label htmlFor={id}>{t('removeReason', lang)}</label>
            <input id={id} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} lang={lang} />
          </div>
          {err && <p role="alert" className="notice">{err}</p>}
          <div className="actions">
            <button type="submit" className="btn primary" disabled={busy}>{t('removeToken', lang)}</button>
            <button type="button" className="btn ghost" onClick={() => setRemoving(false)}>{t('cancel', lang)}</button>
          </div>
        </form>
      )}
    </li>
  );
}

function GiveToken({ lang, sessionKey, run }: { lang: Lang; sessionKey: string; run: Run }) {
  const [query, setQuery] = useState('');
  const [patient, setPatient] = useState<PatientSummary | null>(null);
  const [emergency, setEmergency] = useState(false);
  const [tell, setTell] = useState(true);
  const [err, setErr] = useState<string | null>(null);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!patient) { setErr(t('errChoosePatient', lang)); return; }
    setErr(null);
    const ok = await run(() => issueToken({ sessionKey, patientId: patient.id, emergency, tellPatient: tell }),
      (d) => fill(t('tokenGiven', lang), { n: (d as Token).number }));
    if (ok) { setPatient(null); setQuery(''); setEmergency(false); setTell(true); }
  };
  return (
    <form className="form panel" noValidate aria-label={t('giveToken', lang)} onSubmit={(e) => void submit(e)}>
      <h4>{t('giveToken', lang)}</h4>
      {patient ? (
        <div className="picked">
          <span><strong>{patient.fullName}</strong> · {patient.number}</span>
          <button type="button" className="btn ghost" onClick={() => setPatient(null)}>{t('change', lang)}</button>
        </div>
      ) : (
        <PatientSearch lang={lang} query={query} setQuery={setQuery} label={t('findPatientForToken', lang)}
          action={(p) => <button type="button" className="btn" onClick={() => setPatient(p)}>{t('chooseThis', lang)}<span className="sr-only"> {p.fullName}</span></button>} />
      )}
      <label className="choice"><input type="checkbox" checked={emergency} onChange={(e) => setEmergency(e.target.checked)} /> {t('emergencyToken', lang)}</label>
      <label className="choice"><input type="checkbox" checked={tell} onChange={(e) => setTell(e.target.checked)} /> {t('sendTokenMessage', lang)}</label>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn primary">{t('issueButton', lang)}</button></div>
    </form>
  );
}

function NumberForm({ lang, label, hint, button, busy, submit }: {
  lang: Lang; label: string; hint?: string; button: string; busy: boolean; submit: (n: number) => Promise<boolean>;
}) {
  const [text, setText] = useState('');
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  return (
    <form className="mini-form" noValidate aria-label={label} onSubmit={(e) => {
      e.preventDefault();
      const n = tokenNumber(text);
      if (n == null) { setErr(t('errBadTokenNumber', lang)); return; }
      setErr(null);
      void submit(n).then((ok) => { if (ok) setText(''); });
    }}>
      <Field id={id} label={label} hint={hint}>
        <input id={id} inputMode="numeric" value={text} onChange={(e) => setText(e.target.value)} aria-describedby={hint ? `${id}-hint` : undefined} />
      </Field>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn" disabled={busy}>{button}</button></div>
    </form>
  );
}

function LateForm({ lang, busy, submit }: { lang: Lang; busy: boolean; submit: (minutes: number, tell: boolean) => Promise<boolean> }) {
  const [text, setText] = useState('');
  const [tell, setTell] = useState(true);
  const [err, setErr] = useState<string | null>(null);
  const id = useId();
  return (
    <form className="mini-form" noValidate aria-label={t('doctorLate', lang)} onSubmit={(e) => {
      e.preventDefault();
      const n = Number(text.trim());
      if (!Number.isInteger(n) || n < 5 || n > 240) { setErr(t('errBadMinutes', lang)); return; }
      setErr(null);
      void submit(n, tell);
    }}>
      <Field id={id} label={t('doctorLate', lang)}>
        <input id={id} inputMode="numeric" value={text} onChange={(e) => setText(e.target.value)} />
      </Field>
      <label className="choice"><input type="checkbox" checked={tell} onChange={(e) => setTell(e.target.checked)} /> {t('tellPatients', lang)}</label>
      {err && <p role="alert" className="notice">{err}</p>}
      <div className="actions"><button type="submit" className="btn" disabled={busy}>{t('lateButton', lang)}</button></div>
    </form>
  );
}

function MoveForm({ lang, busy, others, submit }: {
  lang: Lang; busy: boolean; others: Session[]; submit: (to: string, reason: string) => Promise<boolean>;
}) {
  const [to, setTo] = useState('');
  const [reason, setReason] = useState('');
  const [err, setErr] = useState<string | null>(null);
  const sel = useId(), why = useId();
  return (
    <form className="mini-form" noValidate aria-label={t('moveTitle', lang)} onSubmit={(e) => {
      e.preventDefault();
      if (!to) { setErr(t('errMoveTargetClosed', lang)); return; }
      if (!reason.trim()) { setErr(t('errReason', lang)); return; }
      setErr(null);
      void submit(to, reason.trim());
    }}>
      <h4>{t('moveTitle', lang)}</h4>
      <p className="muted small">{t('moveHint', lang)}</p>
      {others.length === 0 ? <p className="muted">{t('noOtherSession', lang)}</p> : (
        <>
          <Field id={sel} label={t('chooseOtherSession', lang)}>
            <select id={sel} value={to} onChange={(e) => setTo(e.target.value)}>
              <option value="">—</option>
              {others.map((o) => <option key={o.key} value={o.key}>{o.doctorName} · {o.start.slice(11, 16)}–{o.end.slice(11, 16)}</option>)}
            </select>
          </Field>
          <Field id={why} label={t('reason', lang)}>
            <input id={why} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} lang={lang} />
          </Field>
          {err && <p role="alert" className="notice">{err}</p>}
          <div className="actions"><button type="submit" className="btn" disabled={busy}>{t('moveButton', lang)}</button></div>
        </>
      )}
    </form>
  );
}

function Field({ id, label, hint, children }: { id: string; label: string; hint?: string; children: ReactNode }) {
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      {children}
      {hint && <p id={`${id}-hint`} className="muted small">{hint}</p>}
    </div>
  );
}
