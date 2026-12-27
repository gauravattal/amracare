// DEV-092 (handbook 9bi): on the doctor's desk, the patient's home BP and sugar from the app, last 30 days: the
// averages, a BP line chart (upper and lower, with the 140/90 lines) and a sugar chart (each on its own axis), and
// the readings as a table. Colours are the validated default categorical slots 1 and 2; each point has a tooltip.
import { useEffect, useState } from 'react';
import { homeReadingTrend, type HomeReading, type HomeTrend as Trend } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const W = 560, H = 160, L = 34, R = 64, T = 10, B = 22;
const WHEN: Record<string, Key> = { FASTING: 'htFasting', AFTER_MEAL: 'htAfterMeal', RANDOM: 'htRandom' };
const day = (iso: string, lang: Lang) => new Date(iso).toLocaleDateString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { day: 'numeric', month: 'short', timeZone: 'Asia/Kolkata' });
const stamp = (iso: string, lang: Lang) => new Date(iso).toLocaleString(lang === 'en' ? 'en-IN' : `${lang}-IN`, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

interface Series { key: string; label: string; cls: string; points: { at: number; v: number; tip: string }[] }

function Chart({ title, series, from, to, min, max, refs, lang }: {
  title: string; series: Series[]; from: number; to: number; min: number; max: number; refs: { v: number; label: string }[]; lang: Lang;
}) {
  const x = (at: number) => L + ((at - from) / Math.max(1, to - from)) * (W - L - R);
  const y = (v: number) => T + (1 - (v - min) / (max - min)) * (H - T - B);
  const ticks: number[] = [];
  for (let v = Math.ceil(min / 50) * 50; v <= max; v += 50) ticks.push(v);
  return (
    <figure className="ht-figure">
      <figcaption className="small">{title}</figcaption>
      {series.length > 1 && (
        <p className="legend small" aria-hidden="true">
          {series.map((s) => <span key={s.key}><span className={`key ${s.cls}`} /> {s.label}</span>)}
        </p>
      )}
      <svg className="ht-chart" viewBox={`0 0 ${W} ${H}`} role="img" aria-label={title}>
        {ticks.map((v) => <g key={v}><line className="grid" x1={L} x2={W - R} y1={y(v)} y2={y(v)} /><text className="tick" x={L - 4} y={y(v) + 3} textAnchor="end">{v}</text></g>)}
        {refs.map((r) => <g key={r.v}><line className="ref" x1={L} x2={W - R} y1={y(r.v)} y2={y(r.v)} /><text className="tick" x={L + 4} y={y(r.v) - 3}>{r.label}</text></g>)}
        <text className="tick" x={L} y={H - 6}>{day(new Date(from).toISOString(), lang)}</text>
        <text className="tick" x={W - R} y={H - 6} textAnchor="end">{day(new Date(to).toISOString(), lang)}</text>
        {series.map((s) => (
          <g key={s.key} className={s.cls}>
            {s.points.length > 1 && <polyline className="line" points={s.points.map((p) => `${x(p.at)},${y(p.v)}`).join(' ')} />}
            {s.points.map((p, i) => (
              <g key={i}>
                <circle className="hit" cx={x(p.at)} cy={y(p.v)} r={9}><title>{p.tip}</title></circle>
                <circle className="dot" cx={x(p.at)} cy={y(p.v)} r={4} />
              </g>
            ))}
            {s.points.length > 0 && series.length > 1 && (
              <text className="tick end-label" x={W - R + 4} y={y(s.points[s.points.length - 1].v) + 3}>{s.label}</text>
            )}
          </g>
        ))}
      </svg>
    </figure>
  );
}

export function HomeTrend({ lang, patientId }: { lang: Lang; patientId: string }) {
  const [trend, setTrend] = useState<Trend | null>(null);
  useEffect(() => { homeReadingTrend(patientId, { days: 30 }).then((r) => setTrend(r.data as Trend)).catch(() => setTrend(null)); }, [patientId]);
  if (!trend) return null;
  if (trend.readings.length === 0) return <p className="muted small">{t('htNone', lang)}</p>;
  const rs = [...trend.readings].reverse();   // oldest first
  const to = Date.now(), from = to - trend.days * 86_400_000;
  const bp = rs.filter((r) => r.kind === 'BP'), sugar = rs.filter((r) => r.kind === 'SUGAR');
  const tipBp = (r: HomeReading) => `${stamp(r.measuredAt, lang)}: ${r.systolic}/${r.diastolic}${r.pulse ? `, ${t('pulse', lang)} ${r.pulse}` : ''}`;
  const tipSugar = (r: HomeReading) => `${stamp(r.measuredAt, lang)}: ${r.glucoseMgDl} mg/dL, ${t(WHEN[r.glucoseWhen ?? 'RANDOM'], lang)}`;
  const at = (r: HomeReading) => new Date(r.measuredAt).getTime();
  return (
    <section className="panel stack" aria-labelledby={`ht-${patientId}`}>
      <h3 id={`ht-${patientId}`}>{t('htTitle', lang)}</h3>
      <p>
        {trend.bpAverage7 && <>{fill(t('htBp7', lang), { avg: trend.bpAverage7, n: String(trend.bpCount7 ?? 0) })} · </>}
        {trend.bpAverage30 && <>{fill(t('htBp30', lang), { avg: trend.bpAverage30, high: String(trend.bpHigh30 ?? 0) })}</>}
        {trend.fastingAverage30 && <> · {fill(t('htSugar30', lang), { avg: trend.fastingAverage30, high: String(trend.sugarHigh30 ?? 0) })}</>}
      </p>
      {bp.length > 0 && (
        <Chart lang={lang} title={t('htBpChart', lang)} from={from} to={to} min={50} max={200} refs={[{ v: 140, label: '140' }, { v: 90, label: '90' }]}
          series={[
            { key: 's', label: t('htUpper', lang), cls: 'ser-1', points: bp.map((r) => ({ at: at(r), v: r.systolic!, tip: tipBp(r) })) },
            { key: 'd', label: t('htLower', lang), cls: 'ser-2', points: bp.map((r) => ({ at: at(r), v: r.diastolic!, tip: tipBp(r) })) },
          ]} />
      )}
      {sugar.length > 0 && (
        <Chart lang={lang} title={t('htSugarChart', lang)} from={from} to={to} min={50} max={Math.max(300, ...sugar.map((r) => r.glucoseMgDl ?? 0))}
          refs={[{ v: 126, label: '126' }]}
          series={[{ key: 'g', label: t('htSugar', lang), cls: 'ser-1', points: sugar.map((r) => ({ at: at(r), v: r.glucoseMgDl!, tip: tipSugar(r) })) }]} />
      )}
      <details className="more">
        <summary>{fill(t('htTable', lang), { n: String(trend.readings.length) })}</summary>
        <div className="table-wrap" tabIndex={0}>
          <table>
            <caption className="sr-only">{t('htTitle', lang)}</caption>
            <thead><tr><th scope="col">{t('htWhen', lang)}</th><th scope="col">{t('htReading', lang)}</th><th scope="col">{t('htNote', lang)}</th></tr></thead>
            <tbody>{trend.readings.map((r) => (
              <tr key={r.id}>
                <td>{stamp(r.measuredAt, lang)}</td>
                <td className={r.level === 'OK' ? undefined : 'warn-text'}>
                  {r.kind === 'BP' ? `${t('htBp', lang)} ${r.systolic}/${r.diastolic}${r.pulse ? ` · ${t('pulse', lang)} ${r.pulse}` : ''}` : `${t('htSugar', lang)} ${r.glucoseMgDl} mg/dL · ${t(WHEN[r.glucoseWhen ?? 'RANDOM'], lang)}`}
                  {r.level !== 'OK' && ` · ${t(r.level === 'HIGH' ? 'htHigh' : 'htLow', lang)}`}
                </td>
                <td>{r.note ?? ''}</td>
              </tr>
            ))}</tbody>
          </table>
        </div>
      </details>
    </section>
  );
}
