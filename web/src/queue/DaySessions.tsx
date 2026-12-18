// A day (Previous day, Today, Next day, a date box) and its sessions as radio buttons; on today also last night's
// session while it is still running (EC-16). The running or first open session is chosen. Used by the OPD queue
// (DEV-027), triage and the doctor's desk (DEV-029). children draws the chosen session.
import { useEffect, useState, type ReactNode } from 'react';
import { listSessions, type Session } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';
import { addDays, datePart, longDate, timeRange, todayIst } from '../schedules/schedules';
import { istNow, queueProblem } from './queue';

export function DaySessions({ lang, branchId, id, children }: {
  lang: Lang; branchId: string | null; id: string; children: (session: Session, others: Session[]) => ReactNode;
}) {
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
        const running = list.find((s) => s.status === 'OPEN' && s.start.slice(0, 16) <= now && s.end.slice(0, 16) > now);
        setKey((k) => (k && list.some((s) => s.key === k) ? k : running?.key ?? list.find((s) => s.status === 'OPEN')?.key ?? list[0]?.key ?? null));
      })
      .catch((e) => { if (live) setError(queueProblem(e, lang)); });
    return () => { live = false; };
  }, [date, today, lang, branchId]);

  const chosen = sessions?.find((s) => s.key === key) ?? null;
  return (
    <section aria-labelledby={`${id}-h`}>
      <div className="row-between">
        <h2 id={`${id}-h`}>{longDate(date, lang)}</h2>
        <div className="actions">
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, -1))}>{t('prevDay', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(today)} disabled={date === today}>{t('today', lang)}</button>
          <button type="button" className="btn ghost" onClick={() => setDate(addDays(date, 1))}>{t('nextDay', lang)}</button>
        </div>
      </div>
      <div className="field date-field">
        <label htmlFor={`${id}-date`}>{t('date', lang)}</label>
        <input id={`${id}-date`} type="date" value={date} onChange={(e) => e.target.value && setDate(e.target.value)} />
      </div>
      {error && <p role="alert" className="notice">{error}</p>}
      {sessions && sessions.length === 0 && <p className="muted">{t('noSessions', lang)}</p>}
      {sessions && sessions.length > 0 && (
        <fieldset className="choices sessions">
          <legend>{t('chooseSession', lang)}</legend>
          {sessions.map((s) => (
            <label key={s.key} className="choice session-choice">
              <input type="radio" name={`${id}-session`} checked={key === s.key} onChange={() => setKey(s.key)} />
              <span>
                <span className="mono">{timeRange(s.start, s.end, lang, datePart(s.end), datePart(s.start))}</span> · {s.doctorName}
                {s.status !== 'OPEN' && <span className="pill warn">{t(`status${s.status}` as Key, lang)}</span>}
              </span>
            </label>
          ))}
        </fieldset>
      )}
      {chosen && <div key={chosen.key}>{children(chosen, (sessions ?? []).filter((s) => s.key !== chosen.key))}</div>}
    </section>
  );
}
