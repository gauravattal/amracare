// DEV-092 (handbook 9bi): the patient logs BP or sugar measured at home; the doctor sees the trend in the
// consultation. A reading is marked high or low against the usual targets only as a hint; entries made by mistake
// can be taken off.
import { useCallback, useEffect, useState } from 'react';
import { StyleSheet, Text, TextInput, View } from 'react-native';
import { ApiProblem } from '../api/client';
import { addHomeReading, myHomeReadings, removeHomeReading, type HomeReading, type HomeReadingGlucoseWhen as GlucoseWhen, type Profile } from '../api/generated/patient';
import { t, type Key } from '../i18n';
import { useSession } from '../session';
import { colors, radius, space, TAP } from '../theme';
import { Body, Busy, Button, Notice, Screen, Title } from '../ui';
import { day } from './RecordScreens';

const WHEN: Record<GlucoseWhen, Key> = { FASTING: 'hlFasting', AFTER_MEAL: 'hlAfterMeal', RANDOM: 'hlRandom' };
const num = (s: string) => (/^\d{2,3}$/.test(s.trim()) ? Number(s.trim()) : null);

export function HomeLogScreen({ profile, onBack }: { profile: Profile; onBack(): void }) {
  const { lang } = useSession();
  const [list, setList] = useState<HomeReading[] | null>(null);
  const [kind, setKind] = useState<'BP' | 'SUGAR'>('BP');
  const [sys, setSys] = useState(''); const [dia, setDia] = useState(''); const [pulse, setPulse] = useState('');
  const [glu, setGlu] = useState(''); const [when, setWhen] = useState<GlucoseWhen>('FASTING');
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const load = useCallback(async () => {
    try { const r = await myHomeReadings(profile.id); if (r.status === 200) setList(r.data); } catch { setNotice(t('recordFailed', lang)); }
  }, [profile.id, lang]);
  useEffect(() => { void load(); }, [load]);

  const save = async () => {
    setNotice(null);
    const body = kind === 'BP'
      ? { kind, systolic: num(sys) ?? undefined, diastolic: num(dia) ?? undefined, pulse: num(pulse) ?? undefined, measuredAt: new Date().toISOString() }
      : { kind, glucoseMgDl: num(glu) ?? undefined, glucoseWhen: when, measuredAt: new Date().toISOString() };
    if (kind === 'BP' ? !body.systolic || !body.diastolic : !('glucoseMgDl' in body) || !body.glucoseMgDl) { setNotice(t('hlFill', lang)); return; }
    setBusy(true);
    try {
      await addHomeReading(profile.id, body);
      setSys(''); setDia(''); setPulse(''); setGlu('');
      setNotice(t('hlSaved', lang));
      await load();
    } catch (e) {
      setNotice(e instanceof ApiProblem && (e.code === 'bad-bp' || e.status === 400) ? t('hlCheck', lang) : t('recordFailed', lang));
    } finally { setBusy(false); }
  };
  const remove = async (id: string) => {
    try { await removeHomeReading(profile.id, id); await load(); } catch { setNotice(t('recordFailed', lang)); }
  };
  const field = (label: string, value: string, set: (v: string) => void) => (
    <TextInput style={s.input} keyboardType="number-pad" maxLength={3} value={value} onChangeText={set} accessibilityLabel={label} placeholder={label} placeholderTextColor={colors.muted} />
  );
  return (
    <Screen>
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
      <Title>{t('homeLog', lang)}</Title>
      <Body muted>{t('hlLead', lang)}</Body>
      <View style={s.row}>
        <Button kind={kind === 'BP' ? 'primary' : 'secondary'} label={t('hlBp', lang)} onPress={() => setKind('BP')} />
        <Button kind={kind === 'SUGAR' ? 'primary' : 'secondary'} label={t('hlSugar', lang)} onPress={() => setKind('SUGAR')} />
      </View>
      {kind === 'BP' ? (
        <View style={s.form}>
          {field(t('hlUpper', lang), sys, setSys)}
          {field(t('hlLower', lang), dia, setDia)}
          {field(t('hlPulse', lang), pulse, setPulse)}
        </View>
      ) : (
        <View style={s.form}>
          {field(t('hlGlucose', lang), glu, setGlu)}
          <View style={s.row}>
            {(['FASTING', 'AFTER_MEAL', 'RANDOM'] as const).map((w) => (
              <Button key={w} kind={when === w ? 'primary' : 'secondary'} label={t(WHEN[w], lang)} onPress={() => setWhen(w)} />
            ))}
          </View>
        </View>
      )}
      {notice && <Notice>{notice}</Notice>}
      <Button disabled={busy} label={t('hlSave', lang)} onPress={() => void save()} />
      <Text style={s.section} accessibilityRole="header">{t('hlRecent', lang)}</Text>
      {list === null && <Busy label={t('loading', lang)} />}
      {list?.length === 0 && <Body muted>{t('hlNone', lang)}</Body>}
      {list?.map((r) => {
        const text = r.kind === 'BP' ? `${t('hlBp', lang)} ${r.systolic}/${r.diastolic}${r.pulse ? ` · ${t('hlPulse', lang)} ${r.pulse}` : ''}`
          : `${t('hlSugar', lang)} ${r.glucoseMgDl} mg/dL · ${t(WHEN[r.glucoseWhen ?? 'RANDOM'], lang)}`;
        const level = r.level === 'HIGH' ? t('hlHigh', lang) : r.level === 'LOW' ? t('hlLow', lang) : '';
        return (
          <View key={r.id} style={s.card}>
            <Text style={s.text}>{[text, level].filter(Boolean).join(' · ')}</Text>
            <Text style={s.sub}>{day(r.measuredAt, lang)}</Text>
            <Button kind="secondary" label={`${t('hlRemove', lang)}: ${text}`} onPress={() => void remove(r.id)} />
          </View>
        );
      })}
    </Screen>
  );
}

const s = StyleSheet.create({
  row: { flexDirection: 'row', flexWrap: 'wrap', gap: space.s },
  form: { gap: space.s },
  input: { minHeight: TAP, borderWidth: 1, borderColor: colors.line, borderRadius: radius, paddingHorizontal: space.m, fontSize: 18, color: colors.ink, backgroundColor: colors.card },
  section: { fontSize: 19, fontWeight: '700', color: colors.ink, marginTop: space.m },
  card: { padding: space.m, backgroundColor: colors.card, borderRadius: radius, borderWidth: 1, borderColor: colors.line, gap: space.xs },
  text: { fontSize: 17, color: colors.ink },
  sub: { fontSize: 15, color: colors.muted },
});
