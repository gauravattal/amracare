// DEV-044 (handbook 9ab): the owner's dashboard (REPORTS_VIEW). Key figures for a period with the change against the
// period before, billed and collected day by day, money and OPD breakdowns, doctors, and what stands now (dues and
// advances held). The figures come from summary tables the server refreshes every 5 minutes; "Refresh now" asks for
// it at once. The chart is drawn in SVG and every number in it is also in the day-by-day table.
import { useCallback, useEffect, useId, useState } from 'react';
import { ApiProblem } from '../api/client';
import { getDashboard, refreshDashboard, type DashboardView, type DashFigures } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { CompareBranches } from './CompareBranches';
import { change, inr, istToday, minutesAgo, paise, PRESETS, range, shares, shortDate, type Preset } from './dashboard';

const RELOAD_MS = 5 * 60_000;
const PRESET_KEY: Record<Preset, Key> = {
  today: 'dbToday', yesterday: 'dbYesterday', '7': 'dbLast7', '30': 'dbLast30', month: 'dbThisMonth', lastMonth: 'dbLastMonth', custom: 'dbCustom',
};

export function OwnerDashboard({ lang, branchCount }: { lang: Lang; branchCount: number }) {
  const today = istToday();
  const [preset, setPreset] = useState<Preset>('30');
  const [custom, setCustom] = useState(range('30', today));
  const [all, setAll] = useState(false);
  const [data, setData] = useState<DashboardView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [now, setNow] = useState(Date.now());
  const id = useId();
  const { from, to } = preset === 'custom' ? custom : range(preset, today);
  const badDates = preset === 'custom' && (!from || !to || from > to);

  const load = useCallback(async () => {
    if (badDates) return;
    setError(null);
    try { setData((await getDashboard({ from, to, allBranches: all })).data as DashboardView); }
    catch (x) { setError(problem(x, lang)); }
  }, [from, to, all, badDates, lang]);
  useEffect(() => { void load(); }, [load]);
  useEffect(() => {
    const tick = setInterval(() => setNow(Date.now()), 60_000);
    const reload = setInterval(() => void load(), RELOAD_MS);
    return () => { clearInterval(tick); clearInterval(reload); };
  }, [load]);

  const refresh = async () => {
    setBusy(true);
    try { await refreshDashboard(); await load(); setNow(Date.now()); }
    catch (x) { setError(problem(x, lang)); }
    finally { setBusy(false); }
  };

  const ago = minutesAgo(data?.refreshedAt, now);
  return (
    <div className="stack dash">
      <div className="dash-controls" role="group" aria-label={t('dbOptions', lang)}>
        <label htmlFor={`${id}-p`}>{t('dbPeriod', lang)}</label>
        <select id={`${id}-p`} value={preset} onChange={(e) => setPreset(e.target.value as Preset)}>
          {[...PRESETS, 'custom' as const].map((p) => <option key={p} value={p}>{t(PRESET_KEY[p], lang)}</option>)}
        </select>
        {preset === 'custom' && <>
          <label htmlFor={`${id}-f`}>{t('dbFrom', lang)}</label>
          <input id={`${id}-f`} type="date" value={custom.from} max={today} onChange={(e) => setCustom({ ...custom, from: e.target.value })} />
          <label htmlFor={`${id}-t`}>{t('dbTo', lang)}</label>
          <input id={`${id}-t`} type="date" value={custom.to} max={today} onChange={(e) => setCustom({ ...custom, to: e.target.value })} />
        </>}
        {branchCount > 1 && <label className="check"><input type="checkbox" checked={all} onChange={(e) => setAll(e.target.checked)} /> {t('dbAllBranches', lang)}</label>}
        <button type="button" className="btn ghost" disabled={busy} onClick={() => void refresh()}>{t('dbRefresh', lang)}</button>
      </div>
      {badDates && <p role="alert" className="notice">{t('dbBadDates', lang)}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {data && <>
        <p role="status" className="muted">
          {fill(t('dbShowing', lang), { from: shortDate(data.from, lang), to: shortDate(data.to, lang), branches: data.branches.map((b) => b.name).join(', ') })}
          {' · '}{ago === null ? t('dbNeverUpdated', lang) : ago === 0 ? t('dbUpdatedNow', lang) : fill(t('dbUpdatedAgo', lang), { n: ago })}
        </p>
        <ul className="tiles" aria-label={t('dbKeyFigures', lang)}>
          <Tile lang={lang} label="dbNetBilled" value={inr(data.totals.netBilled)} now={data.totals.netBilled} before={data.previous.netBilled}
            sub={fill(t('dbBillsCount', lang), { n: data.totals.bills })} />
          <Tile lang={lang} label="dbNetCollected" value={inr(data.totals.netCollected)} now={data.totals.netCollected} before={data.previous.netCollected}
            sub={fill(t('dbRefundsSub', lang), { amount: inr(data.totals.refunds) })} />
          <Tile lang={lang} label="dbNewPatients" value={String(data.totals.newPatients)} now={data.totals.newPatients} before={data.previous.newPatients} />
          <Tile lang={lang} label="dbOpdTokens" value={String(data.totals.tokens)} now={data.totals.tokens} before={data.previous.tokens}
            sub={fill(t('dbSeenNoShow', lang), { seen: data.totals.seen, noShow: data.totals.noShow })} />
          <Tile lang={lang} label="dbDuesNow" value={inr(data.standing.dues)} sub={fill(t('dbDuesBills', lang), { n: data.standing.duesBills })} />
          <Tile lang={lang} label="dbAdvancesHeld" value={inr(data.standing.advances)} sub={t('dbAdvancesSub', lang)} />
        </ul>
        <Chart lang={lang} data={data} />
        {branchCount > 1 && <CompareBranches lang={lang} from={from} to={to} />}
        <div className="dash-grid">
          <Money lang={lang} now={data.totals} before={data.previous} />
          <Opd lang={lang} data={data} />
        </div>
        <details className="panel">
          <summary>{t('dbDayByDay', lang)}</summary>
          <div className="table-wrap">
            <table className="dash-table">
              <thead><tr>
                <th scope="col">{t('dbDate', lang)}</th><th scope="col">{t('dbNewPatients', lang)}</th><th scope="col">{t('dbOpdTokens', lang)}</th>
                <th scope="col">{t('dbSeen', lang)}</th><th scope="col">{t('dbBills', lang)}</th><th scope="col">{t('dbNetBilled', lang)}</th>
                <th scope="col">{t('dbNetCollected', lang)}</th>
              </tr></thead>
              <tbody>{[...data.days].reverse().map((d) => <tr key={d.date}>
                <th scope="row">{shortDate(d.date, lang)}</th><td>{d.figures.newPatients}</td><td>{d.figures.tokens}</td><td>{d.figures.seen}</td>
                <td>{d.figures.bills}</td><td>{inr(d.figures.netBilled, true)}</td><td>{inr(d.figures.netCollected, true)}</td>
              </tr>)}</tbody>
            </table>
          </div>
        </details>
      </>}
    </div>
  );
}

function Tile({ lang, label, value, now, before, sub }: {
  lang: Lang; label: Key; value: string; now?: string | number; before?: string | number; sub?: string;
}) {
  const c = now === undefined || before === undefined ? undefined : change(now, before);
  return (
    <li className="tile">
      <span className="tile-label">{t(label, lang)}</span>
      <span className="tile-value">{value}</span>
      {c !== undefined && <span className="tile-change">
        {c === null ? t('dbNoCompare', lang) : fill(t(c > 0 ? 'dbUp' : c < 0 ? 'dbDown' : 'dbSame', lang), { n: Math.abs(c) })}
      </span>}
      {sub && <span className="tile-sub">{sub}</span>}
    </li>
  );
}

/** Net billed and net collected for each day, as pairs of bars. */
function Chart({ lang, data }: { lang: Lang; data: DashboardView }) {
  const id = useId();
  const billed = data.days.map((d) => paise(d.figures.netBilled)), collected = data.days.map((d) => paise(d.figures.netCollected));
  const h = shares([...billed, ...collected]);
  const n = data.days.length, W = 640, H = 180, gap = n > 60 ? 0 : 2, slot = W / n, bar = Math.max(0.5, (slot - gap) / 2);
  const labelEvery = Math.max(1, Math.ceil(n / 8));
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('dbChartTitle', lang)}</h2>
      <p className="legend"><span className="key billed" aria-hidden="true" /> {t('dbNetBilled', lang)} <span className="key collected" aria-hidden="true" /> {t('dbNetCollected', lang)}</p>
      <svg className="dash-chart" viewBox={`0 0 ${W} ${H + 20}`} role="img"
        aria-label={fill(t('dbChartAlt', lang), { from: shortDate(data.from, lang), to: shortDate(data.to, lang) })}>
        <line x1="0" y1={H} x2={W} y2={H} className="axis" />
        {data.days.map((d, i) => {
          const x = i * slot + gap / 2, hb = h[i] * (H - 4), hc = h[n + i] * (H - 4);
          return (
            <g key={d.date}>
              <rect className="bar billed" x={x} y={H - hb} width={bar} height={hb}><title>{`${shortDate(d.date, lang)}: ${t('dbNetBilled', lang)} ${inr(d.figures.netBilled, true)}`}</title></rect>
              <rect className="bar collected" x={x + bar} y={H - hc} width={bar} height={hc}><title>{`${shortDate(d.date, lang)}: ${t('dbNetCollected', lang)} ${inr(d.figures.netCollected, true)}`}</title></rect>
              {i % labelEvery === 0 && <text x={i === 0 ? x : x + bar} y={H + 15} textAnchor={i === 0 ? 'start' : 'middle'} className="tick">{shortDate(d.date, lang)}</text>}
            </g>
          );
        })}
      </svg>
    </section>
  );
}

function Money({ lang, now, before }: { lang: Lang; now: DashFigures; before: DashFigures }) {
  const id = useId();
  const rows: [Key, keyof DashFigures, boolean?][] = [
    ['dbBilled', 'billed'], ['dbPharmacy', 'pharmacy'], ['dbDiscounts', 'discounts'], ['dbCancelled', 'cancelled'], ['dbNetBilled', 'netBilled', true],
    ['dbCash', 'cash'], ['dbUpi', 'upi'], ['dbCard', 'card'], ['dbRefunds', 'refunds'], ['dbNetCollected', 'netCollected', true],
  ];
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('dbMoney', lang)}</h2>
      <table className="dash-table">
        <thead><tr><th scope="col">{t('dbItem', lang)}</th><th scope="col">{t('dbThisPeriod', lang)}</th><th scope="col">{t('dbBefore', lang)}</th></tr></thead>
        <tbody>{rows.map(([label, k, strong]) => (
          <tr key={k} className={strong ? 'strong' : undefined}>
            <th scope="row">{t(label, lang)}</th><td>{inr(String(now[k]), true)}</td><td>{inr(String(before[k]), true)}</td>
          </tr>))}
        </tbody>
      </table>
    </section>
  );
}

function Opd({ lang, data }: { lang: Lang; data: DashboardView }) {
  const id = useId();
  const f = data.totals;
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('dbOpd', lang)}</h2>
      <p>{fill(t('dbOpdLine', lang), { tokens: f.tokens, seen: f.seen, noShow: f.noShow, visits: f.consultations })}</p>
      {data.doctors.length === 0 ? <p className="muted">{t('dbNoDoctors', lang)}</p> :
        <table className="dash-table">
          <thead><tr><th scope="col">{t('dbDoctor', lang)}</th><th scope="col">{t('dbOpdTokens', lang)}</th><th scope="col">{t('dbSeen', lang)}</th><th scope="col">{t('dbNoShow', lang)}</th></tr></thead>
          <tbody>{data.doctors.map((d) => <tr key={d.doctorId}><th scope="row">{d.name}</th><td>{d.tokens}</td><td>{d.seen}</td><td>{d.noShow}</td></tr>)}</tbody>
        </table>}
    </section>
  );
}

function problem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    if (x.code === 'dashboard-too-long') return t('dbTooLong', lang);
    if (x.code === 'dashboard-dates') return t('dbBadDates', lang);
  }
  return t('dbLoadFailed', lang);
}
