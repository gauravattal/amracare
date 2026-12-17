// DEV-026 Appointments desk: pick a day and a doctor's session, see its slots, book a patient, mark arrival (EC-14),
// delete (cancel) an appointment with a reason, and run the waitlist (EC-15). Rules: appointments.ts; the server
// checks everything again (handbook 9i, 10.1 point 13). The page reloads itself every 30 seconds so offers move on.
import { useCallback, useEffect, useId, useState, type FormEvent, type ReactNode } from 'react';
import {
  acceptWaitlistOffer, bookAppointment, cancelAppointment, checkInAppointment, declineWaitlistOffer, getSessionBook, joinWaitlist,
  listSessions, removeFromWaitlist,
  type Appointment, type PatientSummary, type Session, type SessionBook, type Slot, type WaitlistEntry,
} from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';
import { PatientSearch } from '../reception/Reception';
import { addDays, datePart, hhmm, longDate, timeRange, todayIst } from '../schedules/schedules';
import { activeFirst, appointmentProblem, appointmentState, fill, istTime } from './appointments';

const REFRESH_MS = 30_000;

export function Appointments({ lang, branchId }: { lang: Lang; branchId: string | null }) {
  const [date, setDate] = useState(todayIst());
  const [sessions, setSessions] = useState<Session[] | null>(null);
  const [key, setKey] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const today = todayIst();

  useEffect(() => {
    let live = true;
    setSessions(null); setError(null);
    listSessions({ from: date, days: 1 })
      .then((r) => {
        if (!live) return;
        const list = r.data as Session[];
        setSessions(list);
        setKey((k) => (k && list.some((s) => s.key === k) ? k : list.find((s) => s.status === 'OPEN')?.key ?? list[0]?.key ?? null));
      })
      .catch((e) => { if (live) setError(appointmentProblem(e, lang)); });
    return () => { live = false; };
  }, [date, lang, branchId]);

  return (
    <section aria-labelledby="appt-h">
      <div className="row-between">
        <h2 id="appt-h">{longDate(date, lang)}</h2>
        <div className="actions">
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, -1))}>{t('prevDay', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(today)} disabled={date === today}>{t('today', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, 1))}>{t('nextDay', lang)}</button>
        </div>
      </div>
      <div className="field date-field">
        <label htmlFor="appt-date">{t('date', lang)}</label>
        <input id="appt-date" type="date" value={date} onChange={(e) => e.target.value && setDate(e.target.value)} />
      </div>
      {error && <p role="alert" className="notice">{error}</p>}
      {sessions && sessions.length === 0 && <p className="muted">{t('noSessions', lang)}</p>}
      {sessions && sessions.length > 0 && (
        <fieldset className="choices sessions">
          <legend>{t('chooseSession', lang)}</legend>
          {sessions.map((s) => (
            <label key={s.key} className="choice session-choice">
              <input type="radio" name="session" checked={key === s.key} onChange={() => setKey(s.key)} />
              <span>
                <span className="mono">{timeRange(s.start, s.end, lang, datePart(s.end), datePart(s.start))}</span> · {s.doctorName}
                {s.status !== 'OPEN' && <span className="pill warn">{t(`status${s.status}` as Key, lang)}</span>}
              </span>
            </label>
          ))}
        </fieldset>
      )}
      {key && <Book key={key} lang={lang} sessionKey={key} />}
    </section>
  );
}

// ------------------------------------------------------------------ one session

function Book({ lang, sessionKey }: { lang: Lang; sessionKey: string }) {
  const [book, setBook] = useState<SessionBook | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [showDeleted, setShowDeleted] = useState(false);
  const [booking, setBooking] = useState<string | null>(null);   // slot start being booked
  const [joining, setJoining] = useState(false);

  const load = useCallback(() => {
    getSessionBook({ key: sessionKey, includeCancelled: showDeleted })
      .then((r) => { setBook(r.data as SessionBook); setError(null); })
      .catch((e) => setError(appointmentProblem(e, lang)));
  }, [sessionKey, showDeleted, lang]);
  useEffect(() => {
    load();
    const h = setInterval(load, REFRESH_MS);
    return () => clearInterval(h);
  }, [load]);
  const done = (n: string) => { setNotice(n); setBooking(null); setJoining(false); load(); };

  if (!book) return error ? <p role="alert" className="notice">{error}</p> : <p role="status" className="muted">{t('loading', lang)}</p>;
  const s = book.session;
  const bySlot = new Map(book.appointments.filter((a) => a.status !== 'CANCELLED').map((a) => [a.slotStart, a]));
  const holders = new Map(book.waitlist.filter((w) => w.status === 'OFFERED').map((w) => [w.id, w]));
  const deleted = book.appointments.filter((a) => a.status === 'CANCELLED');
  const range = timeRange(s.start, s.end, lang, datePart(s.end), datePart(s.start));

  return (
    <section className="panel" aria-labelledby="book-h">
      <div className="row-between">
        <h3 id="book-h" className="plain">{s.doctorName} · <span className="mono">{range}</span></h3>
        <p className="muted small">
          {[s.room, `${book.booked} ${t('bookedCount', lang)}`, `${book.free} ${t('freeCount', lang)}`].filter(Boolean).join(' · ')}
          {book.full && <span className="pill warn">{t('tagFull', lang)}</span>}
        </p>
      </div>
      {s.status !== 'OPEN' && <p className="notice" role="note">{t('sessionClosedNote', lang)}{s.reason ? `: ${s.reason}` : ''}</p>}
      {notice && <p role="status" className="success">{notice}</p>}
      {error && <p role="alert" className="notice">{error}</p>}

      <h4>{t('slotsTitle', lang)}</h4>
      <ul className="results" aria-label={t('slotsTitle', lang)}>
        {book.slots.map((slot) => (
          <SlotRow key={slot.start} lang={lang} slot={slot} appt={bySlot.get(slot.start)} holder={slot.heldBy ? holders.get(slot.heldBy) : undefined}
            booking={booking === slot.start} onBook={() => setBooking(slot.start)} onCancelBook={() => setBooking(null)}
            sessionKey={sessionKey} onDone={done} />
        ))}
      </ul>
      {/* appointments outside today's hours (the session was changed after booking) */}
      {book.appointments.filter((a) => a.status !== 'CANCELLED' && !book.slots.some((x) => x.start === a.slotStart)).map((a) => (
        <ul className="results" key={a.id}><ApptRow lang={lang} a={a} onDone={done} /></ul>
      ))}

      <section aria-labelledby="wait-h" className="stack-gap">
        <h4 id="wait-h">{t('waitlist', lang)}</h4>
        <p className="hint">{fill(t('waitlistLead', lang), { minutes: book.offerMinutes })}</p>
        {book.waitlist.length === 0 && <p className="muted">{t('waitlistEmpty', lang)}</p>}
        {book.waitlist.length > 0 && (
          <ul className="results">
            {activeFirst(book.waitlist).map((w) => <WaitRow key={w.id} lang={lang} w={w} onDone={done} />)}
          </ul>
        )}
        {book.full && s.status === 'OPEN' && !joining && (
          <button type="button" className="btn" onClick={() => setJoining(true)}>{t('addToWaitlist', lang)}</button>
        )}
        {joining && (
          <PickPatient lang={lang} label={t('addToWaitlist', lang)} onCancel={() => setJoining(false)}
            submit={async (p) => { await joinWaitlist({ sessionKey, patientId: p.id }); return t('saved', lang); }} onDone={done} />
        )}
      </section>

      <label className="choice">
        <input type="checkbox" checked={showDeleted} onChange={(e) => setShowDeleted(e.target.checked)} /> {t('showDeleted', lang)}
      </label>
      {showDeleted && deleted.length > 0 && (
        <section aria-labelledby="deleted-h">
          <h4 id="deleted-h">{t('deletedTitle', lang)}</h4>
          <ul className="results">
            {deleted.map((a) => (
              <li key={a.id}>
                <div>
                  <span className="mono">{hhmm(a.slotStart)}</span> · <strong>{a.patientName}</strong> · {a.patientNumber}
                  <div className="muted small">{t('deletedOn', lang)} {a.cancelledAt ? istTime(a.cancelledAt) : ''} · {a.cancelReason}</div>
                </div>
              </li>
            ))}
          </ul>
        </section>
      )}
    </section>
  );
}

function SlotRow({ lang, slot, appt, holder, booking, onBook, onCancelBook, sessionKey, onDone }: {
  lang: Lang; slot: Slot; appt?: Appointment; holder?: WaitlistEntry; booking: boolean; onBook: () => void; onCancelBook: () => void;
  sessionKey: string; onDone: (n: string) => void;
}) {
  if (appt) return <ApptRow lang={lang} a={appt} onDone={onDone} />;
  const time = hhmm(slot.start);
  return (
    <li className="stack">
      <div className="row-between">
        <div>
          <span className="mono"><strong>{time}</strong></span> ·{' '}
          {slot.state === 'FREE' && <span>{t('slotFree', lang)}</span>}
          {slot.state === 'PAST' && <span className="muted">{t('slotPast', lang)}</span>}
          {slot.state === 'HELD' && holder && (
            <span>{t('slotHeld', lang)} <strong>{holder.patientName}</strong> {t('heldUntil', lang)} {holder.offerExpiresAt ? istTime(holder.offerExpiresAt) : ''}</span>
          )}
        </div>
        {slot.state === 'FREE' && !booking && (
          <button type="button" className="btn primary" onClick={onBook}>{t('book', lang)}<span className="sr-only"> {time}</span></button>
        )}
      </div>
      {booking && <BookForm lang={lang} sessionKey={sessionKey} slotStart={slot.start} onCancel={onCancelBook} onDone={onDone} />}
    </li>
  );
}

function ApptRow({ lang, a, onDone }: { lang: Lang; a: Appointment; onDone: (n: string) => void }) {
  const [mode, setMode] = useState<'none' | 'delete'>('none');
  const [reason, setReason] = useState('');
  const [tell, setTell] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const time = hhmm(a.slotStart);
  const label = `${time} ${a.patientName}`;
  const run = async (fn: () => Promise<unknown>, notice: string) => {
    setBusy(true); setError(null);
    try { await fn(); onDone(notice); } catch (e) { setError(appointmentProblem(e, lang)); setBusy(false); }
  };
  return (
    <li className="stack">
      <div className="row-between">
        <div>
          <span className="mono"><strong>{time}</strong></span> · <strong>{a.patientName}</strong> · {a.patientNumber}
          <span className={`pill${a.status === 'ARRIVED' && !a.arrivedOnTime ? ' warn' : ''}`}>{t(appointmentState(a), lang)}</span>
          {a.tokenNumber != null && <span className="pill">{fill(t('tokenNo', lang), { n: a.tokenNumber })}</span>}
          <div className="muted small">{[t(`source${a.source}` as Key, lang), a.note].filter(Boolean).join(' · ')}</div>
        </div>
        {mode === 'none' && (
          <div className="actions">
            {a.status === 'BOOKED' && (
              <button type="button" className="btn" disabled={busy}
                onClick={() => void run(() => checkInAppointment(a.id), t('saved', lang))}>{t('checkIn', lang)}<span className="sr-only"> {label}</span></button>
            )}
            <button type="button" className="btn ghost" onClick={() => setMode('delete')}>{t('deleteAppt', lang)}<span className="sr-only"> {label}</span></button>
          </div>
        )}
      </div>
      {error && mode === 'none' && <p role="alert" className="notice">{error}</p>}
      {mode === 'delete' && (
        <form className="form" noValidate aria-label={`${t('deleteAppt', lang)} ${label}`} onSubmit={(e: FormEvent) => {
          e.preventDefault();
          if (!reason.trim()) { setError(t('errReason', lang)); return; }
          void run(() => cancelAppointment(a.id, { reason: reason.trim(), tellPatient: tell }), t('apptDeleted', lang));
        }}>
          <p className="hint">{t('deleteLead', lang)}</p>
          <Field label={t('deleteReason', lang)} value={reason} onChange={setReason} required lang={lang} />
          <label className="choice"><input type="checkbox" checked={tell} onChange={(e) => setTell(e.target.checked)} /> {t('tellPatient', lang)}</label>
          {error && <p role="alert" className="notice">{error}</p>}
          <div className="actions">
            <button className="btn primary" type="submit" disabled={busy}>{t('deleteAppt', lang)}</button>
            <button className="btn ghost" type="button" onClick={() => { setMode('none'); setError(null); }}>{t('cancel', lang)}</button>
          </div>
        </form>
      )}
    </li>
  );
}

function BookForm({ lang, sessionKey, slotStart, onCancel, onDone }: {
  lang: Lang; sessionKey: string; slotStart: string; onCancel: () => void; onDone: (n: string) => void;
}) {
  const [source, setSource] = useState<'DESK' | 'PHONE'>('DESK');
  const [note, setNote] = useState('');
  const [tell, setTell] = useState(false);   // DEV-026A: the patient at the desk needs no message; by phone they do
  return (
    <PickPatient lang={lang} label={`${t('bookSlot', lang)} ${hhmm(slotStart)}`} onCancel={onCancel} onDone={onDone}
      submit={async (p) => {
        await bookAppointment({ sessionKey, slotStart, patientId: p.id, source, note: note.trim() || undefined, tellPatient: tell });
        return t('apptBooked', lang);
      }}>
      <fieldset className="choices">
        <legend>{t('howBooked', lang)}</legend>
        {(['DESK', 'PHONE'] as const).map((x) => (
          <label key={x} className="choice"><input type="radio" name={`src-${slotStart}`} checked={source === x} onChange={() => { setSource(x); setTell(x === 'PHONE'); }} /> {t(`source${x}`, lang)}</label>
        ))}
      </fieldset>
      <Field label={t('note', lang)} value={note} onChange={setNote} lang={lang} />
      <label className="choice"><input type="checkbox" checked={tell} onChange={(e) => setTell(e.target.checked)} /> {t('messagePatient', lang)}</label>
    </PickPatient>
  );
}

/** Find a patient, then submit with them. */
function PickPatient({ lang, label, submit, onCancel, onDone, children }: {
  lang: Lang; label: string; submit: (p: PatientSummary) => Promise<string>; onCancel: () => void; onDone: (n: string) => void; children?: ReactNode;
}) {
  const [query, setQuery] = useState('');
  const [patient, setPatient] = useState<PatientSummary | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const go = async (e: FormEvent) => {
    e.preventDefault();
    if (!patient) { setError(t('errChoosePatient', lang)); return; }
    setBusy(true); setError(null);
    try { onDone(await submit(patient)); } catch (err) { setError(appointmentProblem(err, lang)); setBusy(false); }
  };
  return (
    <form className="form panel" noValidate aria-label={label} onSubmit={go}>
      {patient ? (
        <div className="picked">
          <span><strong>{patient.fullName}</strong> · {patient.number}</span>
          <button type="button" className="btn ghost" onClick={() => setPatient(null)}>{t('change', lang)}</button>
        </div>
      ) : (
        <PatientSearch lang={lang} query={query} setQuery={setQuery} label={t('findPatientToBook', lang)} filter={(p) => !p.unknown}
          action={(p) => <button type="button" className="btn" onClick={() => setPatient(p)}>{t('chooseThis', lang)}<span className="sr-only"> {p.fullName}</span></button>} />
      )}
      {children}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button className="btn primary" type="submit" disabled={busy}>{t(busy ? 'saving' : 'book', lang)}</button>
        <button className="btn ghost" type="button" onClick={onCancel}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}

function WaitRow({ lang, w, onDone }: { lang: Lang; w: WaitlistEntry; onDone: (n: string) => void }) {
  const [removing, setRemoving] = useState(false);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async (fn: () => Promise<unknown>, notice: string) => {
    setBusy(true); setError(null);
    try { await fn(); onDone(notice); } catch (e) { setError(appointmentProblem(e, lang)); setBusy(false); }
  };
  const active = w.status === 'WAITING' || w.status === 'OFFERED';
  return (
    <li className="stack">
      <div className="row-between">
        <div>
          {w.position != null && <span className="mono">{w.position}. </span>}
          <strong>{w.patientName}</strong> · {w.patientNumber}
          <span className={`pill${w.status === 'OFFERED' ? ' warn' : ''}`}>{t(`wait${w.status}` as Key, lang)}</span>
          {w.status === 'OFFERED' && w.offerSlotStart && (
            <div className="small">{hhmm(w.offerSlotStart)} · {t('heldUntil', lang)} {w.offerExpiresAt ? istTime(w.offerExpiresAt) : ''}</div>
          )}
          {w.resolveReason && <div className="muted small">{w.resolveReason}</div>}
        </div>
        {active && !removing && (
          <div className="actions">
            {w.status === 'OFFERED' && (
              <>
                <button type="button" className="btn primary" disabled={busy}
                  onClick={() => void run(() => acceptWaitlistOffer(w.id), t('apptBooked', lang))}>{t('acceptOffer', lang)}<span className="sr-only"> {w.patientName}</span></button>
                <button type="button" className="btn" disabled={busy}
                  onClick={() => void run(() => declineWaitlistOffer(w.id), t('saved', lang))}>{t('declineOffer', lang)}<span className="sr-only"> {w.patientName}</span></button>
              </>
            )}
            <button type="button" className="btn ghost" onClick={() => setRemoving(true)}>{t('removeFromList', lang)}<span className="sr-only"> {w.patientName}</span></button>
          </div>
        )}
      </div>
      {error && <p role="alert" className="notice">{error}</p>}
      {removing && (
        <form className="form" noValidate onSubmit={(e: FormEvent) => {
          e.preventDefault();
          if (!reason.trim()) { setError(t('errReason', lang)); return; }
          void run(() => removeFromWaitlist(w.id, { reason: reason.trim() }), t('saved', lang));
        }}>
          <Field label={t('reason', lang)} value={reason} onChange={setReason} required lang={lang} />
          <div className="actions">
            <button className="btn primary" type="submit" disabled={busy}>{t('removeFromList', lang)}</button>
            <button className="btn ghost" type="button" onClick={() => setRemoving(false)}>{t('cancel', lang)}</button>
          </div>
        </form>
      )}
    </li>
  );
}

function Field({ label, value, onChange, required, lang }: { label: string; value: string; onChange: (v: string) => void; required?: boolean; lang: Lang }) {
  const id = useId();
  return (
    <div className="field">
      <label htmlFor={id}>{label}{required && <span className="req"> ({t('required', lang)})</span>}</label>
      <input id={id} type="text" value={value} onChange={(e) => onChange(e.target.value)} aria-required={required || undefined} />
    </div>
  );
}
