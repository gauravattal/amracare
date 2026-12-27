// DEV-097 (handbook 9ab): the owner compares branches on one screen. For the dashboard's period: each branch's net
// billed and collected, new patients and OPD tokens (with the change on the period before), dues and advances now,
// and the sum; a bar chart of one chosen measure, branch by branch, with the value on each bar. Same summary tables
// as the dashboard. Drawn in SVG; every number in the chart is also in the table.
import { useEffect, useId, useState } from 'react';
import { compareBranches, type DashBranches, type DashFigures } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';
import { change, inr, paise } from './dashboard';

type Measure = 'netBilled' | 'netCollected' | 'newPatients' | 'tokens';
const MEASURES: Measure[] = ['netBilled', 'netCollected', 'newPatients', 'tokens'];
const LABEL: Record<Measure, Key> = { netBilled: 'dbNetBilled', netCollected: 'dbNetCollected', newPatients: 'dbNewPatients', tokens: 'dbOpdTokens' };
const money = (m: Measure) => m === 'netBilled' || m === 'netCollected';
const value = (f: DashFigures, m: Measure) => (money(m) ? Number(paise(f[m] as string)) / 100 : Number(f[m]));
const rupees = (p: bigint) => `${p / 100n}.${(p % 100n).toString().padStart(2, '0')}`;
const shown = (f: DashFigures, m: Measure) => (money(m) ? inr(f[m] as string) : String(f[m]));

function Change({ lang, now, before }: { lang: Lang; now: string | number; before: string | number }) {
  const c = change(now, before);
  if (c === null || c === undefined) return null;
  const full = fill(t(c > 0 ? 'dbUp' : c < 0 ? 'dbDown' : 'dbSame', lang), { n: Math.abs(c) });
  return <span className="muted small"> <span aria-hidden="true">{c > 0 ? `▲ ${c}%` : c < 0 ? `▼ ${-c}%` : '='}</span><span className="sr-only">{full}</span></span>;
}

export function CompareBranches({ lang, from, to }: { lang: Lang; from: string; to: string }) {
  const id = useId();
  const [data, setData] = useState<DashBranches | null>(null);
  const [measure, setMeasure] = useState<Measure>('netBilled');
  useEffect(() => { compareBranches({ from, to }).then((r) => setData(r.data as DashBranches)).catch(() => setData(null)); }, [from, to]);
  if (!data || data.branches.length < 2) return null;
  const vals = data.branches.map((b) => value(b.totals, measure));
  const max = Math.max(1, ...vals);
  const W = 640, row = 30, L = 150, R = 110, H = data.branches.length * row + 8;
  return (
    <section className="panel" aria-labelledby={`${id}-h`}>
      <h3 id={`${id}-h`}>{t('cbTitle', lang)}</h3>
      <div className="dash-controls">
        <label htmlFor={`${id}-m`}>{t('cbMeasure', lang)}</label>
        <select id={`${id}-m`} value={measure} onChange={(e) => setMeasure(e.target.value as Measure)}>
          {MEASURES.map((m) => <option key={m} value={m}>{t(LABEL[m], lang)}</option>)}
        </select>
      </div>
      <svg className="cb-chart" viewBox={`0 0 ${W} ${H}`} role="img" aria-label={fill(t('cbChart', lang), { measure: t(LABEL[measure], lang) })}>
        {data.branches.map((b, i) => {
          const w = Math.max(2, (vals[i] / max) * (W - L - R));
          const y = 4 + i * row;
          return (
            <g key={b.branch.id}>
              <text className="tick" x={L - 8} y={y + row / 2 + 1} textAnchor="end">{b.branch.name}</text>
              <rect className="bar" x={L} y={y + 5} width={w} height={row - 10} rx={4}>
                <title>{`${b.branch.name}: ${shown(b.totals, measure)}`}</title>
              </rect>
              <text className="tick value" x={L + w + 6} y={y + row / 2 + 1}>{shown(b.totals, measure)}</text>
            </g>
          );
        })}
      </svg>
      <div className="table-wrap" tabIndex={0}>
        <table className="dash-table">
          <caption className="sr-only">{t('cbTitle', lang)}</caption>
          <thead><tr>
            <th scope="col">{t('cbBranch', lang)}</th><th scope="col">{t('dbNetBilled', lang)}</th><th scope="col">{t('dbNetCollected', lang)}</th>
            <th scope="col">{t('dbNewPatients', lang)}</th><th scope="col">{t('dbOpdTokens', lang)}</th><th scope="col">{t('dbDuesNow', lang)}</th>
            <th scope="col">{t('dbAdvancesHeld', lang)}</th>
          </tr></thead>
          <tbody>
            {data.branches.map((b) => (
              <tr key={b.branch.id}>
                <th scope="row">{b.branch.name}</th>
                <td>{inr(b.totals.netBilled)}<Change lang={lang} now={b.totals.netBilled} before={b.previous.netBilled} /></td>
                <td>{inr(b.totals.netCollected)}<Change lang={lang} now={b.totals.netCollected} before={b.previous.netCollected} /></td>
                <td>{b.totals.newPatients}<Change lang={lang} now={b.totals.newPatients} before={b.previous.newPatients} /></td>
                <td>{b.totals.tokens}<Change lang={lang} now={b.totals.tokens} before={b.previous.tokens} /></td>
                <td>{inr(b.standing.dues)}</td>
                <td>{inr(b.standing.advances)}</td>
              </tr>
            ))}
          </tbody>
          <tfoot><tr>
            <th scope="row">{t('cbAll', lang)}</th><td>{inr(data.totals.netBilled)}</td><td>{inr(data.totals.netCollected)}</td>
            <td>{data.totals.newPatients}</td><td>{data.totals.tokens}</td>
            <td>{inr(rupees(data.branches.reduce((s, b) => s + paise(b.standing.dues), 0n)))}</td>
            <td>{inr(rupees(data.branches.reduce((s, b) => s + paise(b.standing.advances), 0n)))}</td>
          </tr></tfoot>
        </table>
      </div>
    </section>
  );
}
