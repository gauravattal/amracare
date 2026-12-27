// DEV-093 (EC-09, handbook 9bj): who at the hospital opened this person's record, with their role, the branch and
// when (last 12 months). Several opens of the same part within an hour are shown once, "(3 times)".
import { useCallback, useEffect, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { whoOpenedMyRecord, type AppRecordAccess, type Profile } from '../api/generated/patient';
import { t, type Key, type Lang } from '../i18n';
import { useSession } from '../session';
import { colors, radius, space } from '../theme';
import { Body, Busy, Button, Notice, Screen, Title } from '../ui';

const LOCALE: Record<Lang, string> = { en: 'en-IN', mr: 'mr-IN', hi: 'hi-IN' };
const ROLE: Record<string, Key> = {
  doctor: 'alDoctor', nurse: 'alNurse', reception: 'alReception', pharmacist: 'alPharmacist', billing: 'alBilling', admin: 'alAdmin', owner: 'alOwner',
  'platform-ops': 'alSupport',
};
const WHAT: Record<string, Key> = {
  details: 'alDetails', consultation: 'alConsultation', visits: 'alVisits', prescription: 'alPrescription', vitals: 'alVitals',
  'lab-results': 'alLabResults', 'lab-report': 'alLabReport', 'home-readings': 'alHomeReadings', teleconsultation: 'alTeleconsult',
};
export function stamp(iso: string, lang: Lang): string {
  try { return new Date(iso).toLocaleString(LOCALE[lang], { day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit', timeZone: 'Asia/Kolkata' }); }
  catch { return iso.slice(0, 16).replace('T', ' '); }
}

export function AccessLogScreen({ profile, onBack }: { profile: Profile; onBack(): void }) {
  const { lang } = useSession();
  const [list, setList] = useState<AppRecordAccess[] | null>(null);
  const [failed, setFailed] = useState(false);
  const load = useCallback(async () => {
    setFailed(false);
    try { const r = await whoOpenedMyRecord(profile.id); if (r.status !== 200) throw new Error(); setList(r.data); } catch { setFailed(true); }
  }, [profile.id]);
  useEffect(() => { void load(); }, [load]);
  return (
    <Screen>
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
      <Title>{t('accessLog', lang)}</Title>
      <Body muted>{t('alLead', lang)}</Body>
      {failed && <><Notice>{t('recordFailed', lang)}</Notice><Button label={t('tryAgain', lang)} onPress={() => void load()} /></>}
      {!failed && list === null && <Busy label={t('loading', lang)} />}
      {list?.length === 0 && <Body>{t('alNone', lang)}</Body>}
      <View style={s.list}>
        {list?.map((a, i) => {
          const role = a.roles.map((r) => (ROLE[r] ? t(ROLE[r], lang) : r)).join(', ');
          const what = WHAT[a.what] ? t(WHAT[a.what], lang) : a.what;
          const times = a.times > 1 ? ` (${a.times} ${t('alTimes', lang)})` : '';
          return (
            <View key={i} style={s.card} accessible accessibilityLabel={[a.name, role, what + times, a.branch ?? '', stamp(a.at, lang)].filter(Boolean).join(', ')}>
              <Text style={s.head}>{`${a.name} · ${role}`}</Text>
              <Text style={s.text}>{`${what}${times}`}</Text>
              <Text style={s.sub}>{[stamp(a.at, lang), a.branch].filter(Boolean).join(' · ')}</Text>
            </View>
          );
        })}
      </View>
      <Body muted>{t('alAsk', lang)}</Body>
    </Screen>
  );
}

const s = StyleSheet.create({
  list: { gap: space.s },
  card: { padding: space.m, backgroundColor: colors.card, borderRadius: radius, borderWidth: 1, borderColor: colors.line, gap: space.xs },
  head: { fontSize: 17, fontWeight: '700', color: colors.navy },
  text: { fontSize: 17, color: colors.ink },
  sub: { fontSize: 15, color: colors.muted },
});
