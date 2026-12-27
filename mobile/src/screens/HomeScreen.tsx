import { useCallback, useEffect, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { getPatientMessages, type PatientMeResponse, type Profile } from '../api/generated/patient';
import { t, type Key } from '../i18n';
import { formatPhone } from '../profiles';
import { onNotificationTap, setAppBadge } from '../push';
import { useSession } from '../session';
import { colors, radius, space } from '../theme';
import { Body, Brand, Button, LanguagePicker, Screen, Title } from '../ui';
import { MessagesScreen } from './MessagesScreen';
import { PrivacyScreen } from './PrivacyScreen';
import { BillsScreen, VisitsScreen } from './RecordScreens';
import { HomeLogScreen } from './HomeLogScreen';
import { AccessLogScreen } from './AccessLogScreen';

type Section = 'visits' | 'prescriptions' | 'bills' | 'reports' | 'homeLog';
const SECTIONS: Section[] = ['visits', 'prescriptions', 'bills', 'reports', 'homeLog'];
const NOTE: Record<Section, Key> = { visits: 'visitsNote', prescriptions: 'prescriptionsNote', bills: 'billsNote', reports: 'reportsNote', homeLog: 'homeLogNote' };

export function HomeScreen({ me, profile }: { me: PatientMeResponse; profile: Profile }) {
  const { lang, setLang, signOut, pickAgain } = useSession();
  const [view, setView] = useState<'home' | 'messages' | 'privacy' | 'access' | Section>('home');
  const [unread, setUnread] = useState(0);
  const name = profile.name || t('noName', lang);

  const countUnread = useCallback(async () => {
    try {
      const r = await getPatientMessages({ limit: 1 });
      if (r.status === 200) { setUnread(r.data.unread ?? 0); void setAppBadge(r.data.unread ?? 0); }
    } catch { /* offline: no count */ }
  }, []);

  useEffect(() => { if (view === 'home') void countUnread(); }, [view, countUnread]);
  useEffect(() => onNotificationTap(() => setView('messages')), []);   // DEV-026A: a tapped notification opens Messages

  if (view === 'messages') return <MessagesScreen onBack={() => setView('home')} />;
  if (view === 'privacy') return <PrivacyScreen onBack={() => setView('home')} />;   // DEV-045
  if (view === 'access') return <AccessLogScreen profile={profile} onBack={() => setView('home')} />;   // DEV-093
  if (view === 'homeLog') return <HomeLogScreen profile={profile} onBack={() => setView('home')} />;   // DEV-092
  if (view === 'bills') return <BillsScreen profile={profile} onBack={() => setView('home')} />;   // DEV-090
  if (view === 'visits' || view === 'prescriptions' || view === 'reports') return <VisitsScreen profile={profile} view={view} onBack={() => setView('home')} />;
  const messagesLabel = unread > 0 ? `${t('messages', lang)} (${unread} ${t('unread', lang)})` : t('messages', lang);
  return (
    <Screen>
      <Brand lang={lang} />
      <Title>{profile.name ? `${t('hello', lang)}, ${profile.name}` : t('hello', lang)}</Title>
      <Body muted>{`${t('signedInWith', lang)} ${formatPhone(me.phone)}`}</Body>
      <Button label={messagesLabel} onPress={() => setView('messages')} />
      <View style={s.grid}>
        {SECTIONS.map((k) => (
          <Pressable key={k} style={({ pressed }) => [s.tile, pressed && s.pressed]} accessibilityRole="button"
            accessibilityLabel={`${t(k, lang)}, ${t(NOTE[k], lang)}`} onPress={() => setView(k)}>
            <Text style={s.tileTitle}>{t(k, lang)}</Text>
            <Text style={s.tileNote}>{t(NOTE[k], lang)}</Text>
          </Pressable>
        ))}
      </View>
      {me.profiles.length > 1 && (
        <Button kind="secondary" label={`${t('switchPerson', lang)} (${name})`} onPress={pickAgain} />
      )}
      <Button kind="secondary" label={t('privacy', lang)} onPress={() => setView('privacy')} />
      <Button kind="secondary" label={t('accessLog', lang)} onPress={() => setView('access')} />
      <Body muted>{t('language', lang)}</Body>
      <LanguagePicker lang={lang} onChange={setLang} />
      <Button kind="secondary" label={t('signOut', lang)} onPress={() => void signOut()} />
    </Screen>
  );
}

const s = StyleSheet.create({
  grid: { flexDirection: 'row', flexWrap: 'wrap', gap: space.s },
  tile: { flexBasis: '47%', flexGrow: 1, minHeight: 96, padding: space.m, backgroundColor: colors.card, borderRadius: radius, borderWidth: 1, borderColor: colors.line, borderTopWidth: 4, borderTopColor: colors.orange, gap: space.xs },
  tileTitle: { fontSize: 18, fontWeight: '700', color: colors.navy },
  tileNote: { fontSize: 15, color: colors.muted },
  pressed: { opacity: 0.7 },
});
