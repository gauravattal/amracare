// DEV-031 Medicines (DRUG_MANAGE: admin, owner, pharmacist): the hospital's medicine list that prescriptions use.
// Find, add, change or switch off a medicine (never deleted), and add AmraCare's starter list in one go. The dose
// limits and drug groups here drive the prescription safety checks (handbook 9n).
import { useCallback, useEffect, useId, useState, type FormEvent } from 'react';
import { addDrug, addStarterDrugs, searchDrugs, updateDrug, type Drug, type DrugInput, type StarterResult } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { rxProblem, splitList, unitText } from '../clinical/rx';
import { t, type Key, type Lang } from '../i18n';

const FORMS = ['TABLET', 'CAPSULE', 'SYRUP', 'DROPS', 'INJECTION', 'INHALER', 'CREAM', 'SACHET', 'OTHER'] as const;
const UNITS = ['TABLET', 'CAPSULE', 'ML', 'MG', 'DROP', 'PUFF', 'SACHET', 'APPLICATION', 'UNIT'] as const;
const formKey = (f: Drug['form']): Key => `form${f}` as Key;

export function Medicines({ lang }: { lang: Lang }) {
  const [q, setQ] = useState('');
  const [showOff, setShowOff] = useState(false);
  const [list, setList] = useState<Drug[] | null>(null);
  const [editing, setEditing] = useState<Drug | 'new' | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const load = useCallback(() => {
    searchDrugs({ q: q.trim(), includeInactive: showOff, limit: 200 }).then((r) => setList(r.data as Drug[]))
      .catch((e) => { setList([]); setError(rxProblem(e, lang)); });
  }, [q, showOff, lang]);
  useEffect(() => { const h = setTimeout(load, 250); return () => clearTimeout(h); }, [load]);

  const starter = async () => {
    setError(null);
    try {
      const r = (await addStarterDrugs()).data as StarterResult;
      setNote(fill(t('drugStarterDone', lang), { added: r.added, there: r.alreadyThere }));
      load();
    } catch (e) { setError(rxProblem(e, lang)); }
  };

  return (
    <section className="panel stack">
      <p className="muted small">{t('drugLimitsNote', lang)}</p>
      {note && <p role="status" className="success">{note}</p>}
      {error && <p role="alert" className="notice">{error}</p>}
      {editing ? (
        <DrugEditor lang={lang} drug={editing === 'new' ? null : editing} onDone={(saved) => {
          setEditing(null);
          if (saved) { setNote(fill(t('drugSaved', lang), { name: saved.label })); load(); }
        }} />
      ) : (
        <>
          <div className="actions">
            <button type="button" className="btn primary" onClick={() => { setEditing('new'); setNote(null); }}>{t('drugAdd', lang)}</button>
            <button type="button" className="btn" onClick={() => void starter()}>{t('drugStarter', lang)}</button>
          </div>
          <div className="field">
            <label htmlFor={`${id}-q`}>{t('drugSearch', lang)}</label>
            <input id={`${id}-q`} type="search" value={q} onChange={(e) => setQ(e.target.value)} autoComplete="off" />
          </div>
          <label className="choice"><input type="checkbox" checked={showOff} onChange={(e) => setShowOff(e.target.checked)} /> {t('drugShowOff', lang)}</label>
          {list === null ? <p role="status" className="muted">{t('loading', lang)}</p> : list.length === 0 ? <p className="muted">{t('drugNone', lang)}</p> : (
            <ul className="results" aria-label={t('medicines', lang)}>
              {list.map((d) => (
                <li key={d.id}>
                  <span>
                    <strong>{d.label}</strong>{!d.active && <span className="pill warn">{t('drugOff', lang)}</span>}<br />
                    <span className="muted small">
                      {[d.ingredients.join(' + '), d.classes.join(', '),
                        d.childMgPerKgDayMin != null ? fill(t('drugChildRange', lang), { min: d.childMgPerKgDayMin, max: d.childMgPerKgDayMax ?? '' }) : '',
                        d.adultMaxMgDay != null ? fill(t('drugMaxDay', lang), { max: d.adultMaxMgDay }) : ''].filter(Boolean).join(' · ')}
                    </span>
                  </span>
                  <button type="button" className="btn ghost" aria-label={`${t('drugEdit', lang)}: ${d.label}`} onClick={() => { setEditing(d); setNote(null); }}>{t('drugEdit', lang)}</button>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
    </section>
  );
}

const str = (x: number | undefined | null): string => (x == null ? '' : String(x));
const optNum = (s: string): number | undefined => (s.trim() ? Number(s.trim().replace(',', '.')) : undefined);

function DrugEditor({ lang, drug, onDone }: { lang: Lang; drug: Drug | null; onDone: (saved: Drug | null) => void }) {
  const [f, setF] = useState({
    generic: drug?.genericName ?? '', brand: drug?.brandName ?? '', form: drug?.form ?? 'TABLET', strength: drug?.strength ?? '',
    unit: drug?.doseUnit ?? 'TABLET', mg: str(drug?.mgPerUnit), ingredients: drug?.ingredients.join(', ') ?? '',
    classes: drug?.classes.join(', ') ?? '', childMin: str(drug?.childMgPerKgDayMin), childMax: str(drug?.childMgPerKgDayMax),
    adultMax: str(drug?.adultMaxMgDay), active: drug?.active ?? true,
  });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const text = (k: keyof typeof f, label: Key, extra: { inputMode?: 'decimal'; required?: boolean } = {}) => (
    <div className="field">
      <label htmlFor={`${id}-${k}`}>{t(label, lang)}</label>
      <input id={`${id}-${k}`} value={f[k] as string} inputMode={extra.inputMode} required={extra.required}
        onChange={(e) => setF({ ...f, [k]: e.target.value })} />
    </div>
  );
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!f.generic.trim() || !f.strength.trim()) { setError(t('errRxInput', lang)); return; }
    const nums = [f.mg, f.childMin, f.childMax, f.adultMax].map(optNum);
    if (nums.some((x) => x !== undefined && (!Number.isFinite(x) || x <= 0))) { setError(t('errRxInput', lang)); return; }
    if ((nums[1] === undefined) !== (nums[2] === undefined)) { setError(t('errChildRange', lang)); return; }
    const body: DrugInput = {
      genericName: f.generic.trim(), brandName: f.brand.trim() || undefined, form: f.form, strength: f.strength.trim(), doseUnit: f.unit,
      mgPerUnit: nums[0], ingredients: splitList(f.ingredients), classes: splitList(f.classes), childMgPerKgDayMin: nums[1],
      childMgPerKgDayMax: nums[2], adultMaxMgDay: nums[3], defaultRoute: drug?.defaultRoute, active: drug ? f.active : undefined,
      version: drug?.version,
    };
    setBusy(true); setError(null);
    try {
      const r = drug ? await updateDrug(drug.id, body) : await addDrug(body);
      onDone(r.data as Drug);
    } catch (x) { setError(rxProblem(x, lang)); } finally { setBusy(false); }
  };
  return (
    <form className="drug-form stack" noValidate onSubmit={(e) => void submit(e)} aria-label={drug ? `${t('drugEdit', lang)}: ${drug.label}` : t('drugAdd', lang)}>
      <div className="rx-grid">
        {text('generic', 'drugGeneric', { required: true })}
        {text('brand', 'drugBrand')}
        <div className="field"><label htmlFor={`${id}-form`}>{t('drugForm', lang)}</label>
          <select id={`${id}-form`} value={f.form} onChange={(e) => setF({ ...f, form: e.target.value as Drug['form'] })}>
            {FORMS.map((x) => <option key={x} value={x}>{t(formKey(x), lang)}</option>)}
          </select></div>
        {text('strength', 'drugStrength', { required: true })}
        <div className="field"><label htmlFor={`${id}-unit`}>{t('drugUnit', lang)}</label>
          <select id={`${id}-unit`} value={f.unit} onChange={(e) => setF({ ...f, unit: e.target.value as Drug['doseUnit'] })}>
            {UNITS.map((x) => <option key={x} value={x}>{unitText(x, lang)}</option>)}
          </select></div>
        {text('mg', 'drugMgPerUnit', { inputMode: 'decimal' })}
        {text('ingredients', 'drugIngredients')}
        {text('classes', 'drugClasses')}
        {text('childMin', 'drugChildMin', { inputMode: 'decimal' })}
        {text('childMax', 'drugChildMax', { inputMode: 'decimal' })}
        {text('adultMax', 'drugAdultMax', { inputMode: 'decimal' })}
      </div>
      {drug && <label className="choice"><input type="checkbox" checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} /> {t('drugActive', lang)}</label>}
      {error && <p role="alert" className="notice">{error}</p>}
      <div className="actions">
        <button type="submit" className="btn primary" disabled={busy}>{t('save', lang)}</button>
        <button type="button" className="btn ghost" onClick={() => onDone(null)}>{t('cancel', lang)}</button>
      </div>
    </form>
  );
}
