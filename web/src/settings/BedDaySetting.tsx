// DEV-056 how this branch counts bed days (handbook 9ap). SETTINGS_MANAGE; the server checks again. New admissions use
// the rule; a stay already begun keeps the rule it started with.
import { useEffect, useState, type FormEvent } from 'react';
import { ApiProblem } from '../api/client';
import { getIpdSetting, saveIpdSetting, type IpdSetting, type IpdSettingBedDayRule } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const RULES: readonly { value: IpdSettingBedDayRule; label: Key; hint: Key }[] = [
  { value: 'CALENDAR_DAY', label: 'bdCalendar', hint: 'bdCalendarHint' },
  { value: 'TWENTY_FOUR_HOURS', label: 'bdCycle', hint: 'bdCycleHint' },
  { value: 'MINIMUM_STAY', label: 'bdMinimum', hint: 'bdMinimumHint' },
];

export function BedDaySetting({ lang, branchName }: { lang: Lang; branchName: string }) {
  const [saved, setSaved] = useState<IpdSetting | null>(null);
  const [rule, setRule] = useState<IpdSettingBedDayRule>('CALENDAR_DAY');
  const [hours, setHours] = useState('6');
  const [low, setLow] = useState('5000');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  useEffect(() => {
    getIpdSetting().then((r) => { const s = r.data as IpdSetting; setSaved(s); setRule(s.bedDayRule); setHours(String(s.minStayHours ?? 6)); setLow((s.lowDeposit ?? '5000.00').replace(/\.00$/, '')); }).catch(() => setSaved(null));
  }, []);
  if (!saved) return null;
  const save = async (e: FormEvent) => {
    e.preventDefault();
    const h = Number(hours);
    if (rule === 'MINIMUM_STAY' && (!Number.isInteger(h) || h < 1 || h > 23)) { setMsg({ ok: false, text: t('bdErrHours', lang) }); return; }
    if (!/^\d{1,7}(\.\d{1,2})?$/.test(low.trim())) { setMsg({ ok: false, text: t('bdErrLow', lang) }); return; }
    try {
      const s = (await saveIpdSetting({ bedDayRule: rule, minStayHours: Number.isInteger(h) && h >= 1 && h <= 23 ? h : 6, version: saved.version ?? 1, lowDeposit: low.trim() })).data as IpdSetting;
      setSaved(s);
      setMsg({ ok: true, text: t('bdSaved', lang) });
    } catch (x) {
      setMsg({ ok: false, text: x instanceof ApiProblem && x.code === 'setting-changed' ? t('errDrugChanged', lang) : x instanceof ApiProblem && x.status === 403 ? t('errDenied', lang) : t('errGeneric', lang) });
    }
  };
  return (
    <section aria-labelledby="bed-days-h">
      <h2 id="bed-days-h">{t('bdTitle', lang)}</h2>
      <p className="muted">{fill(t('bdLead', lang), { branch: branchName })}</p>
      {msg && <p role={msg.ok ? 'status' : 'alert'} className={msg.ok ? 'success' : 'notice'}>{msg.text}</p>}
      <form onSubmit={(e) => void save(e)} className="stack-gap" noValidate>
        <fieldset className="choices">
          <legend>{t('bdCount', lang)}</legend>
          {RULES.map((r) => (
            <label key={r.value} className="choice">
              <input type="radio" name="bed-day-rule" value={r.value} checked={rule === r.value} onChange={() => { setRule(r.value); setMsg(null); }} />
              <span>{t(r.label, lang)}<br /><span className="muted small">{t(r.hint, lang)}</span></span>
            </label>
          ))}
        </fieldset>
        {rule === 'MINIMUM_STAY' && (
          <div className="field"><label htmlFor="bed-min-hours">{t('bdHours', lang)}</label>
            <input id="bed-min-hours" inputMode="numeric" className="qty" value={hours} onChange={(e) => setHours(e.target.value)} /></div>
        )}
        <p className="muted small">{t('bdOnlyNew', lang)}</p>
        <div className="field"><label htmlFor="bed-low-deposit">{t('bdLow', lang)}</label>
          <input id="bed-low-deposit" inputMode="decimal" value={low} onChange={(e) => setLow(e.target.value)} /></div>
        <div className="actions"><button type="submit" className="btn" disabled={rule === saved.bedDayRule && (rule !== 'MINIMUM_STAY' || hours === String(saved.minStayHours)) && low.trim() === (saved.lowDeposit ?? '5000.00').replace(/\.00$/, '')}>{t('bdSave', lang)}</button></div>
      </form>
    </section>
  );
}
