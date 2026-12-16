import { StyleSheet, Text, View } from 'react-native';
import type { PatientMeResponse, Profile } from '../api/generated/patient';
import { t, type Key } from '../i18n';
import { formatPhone } from '../profiles';
import { useSession } from '../session';
import { colors, radius, space } from '../theme';
import { Body, Brand, Button, LanguagePicker, Screen, Title } from '../ui';

const SECTIONS: Key[] = ['visits', 'prescriptions', 'bills', 'reports'];

export function HomeScreen({ me, profile }: { me: PatientMeResponse; profile: Profile }) {
  const { lang, setLang, signOut, pickAgain } = useSession();
  const name = profile.name || t('noName', lang);
  return (
    <Screen>
      <Brand lang={lang} />
      <Title>{profile.name ? `${t('hello', lang)}, ${profile.name}` : t('hello', lang)}</Title>
      <Body muted>{`${t('signedInWith', lang)} ${formatPhone(me.phone)}`}</Body>
      <View style={s.grid}>
        {SECTIONS.map((k) => (
          <View key={k} style={s.tile} accessible accessibilityLabel={`${t(k, lang)}, ${t('comingSoon', lang)}`}>
            <Text style={s.tileTitle}>{t(k, lang)}</Text>
            <Text style={s.tileNote}>{t('comingSoon', lang)}</Text>
          </View>
        ))}
      </View>
      {me.profiles.length > 1 && (
        <Button kind="secondary" label={`${t('switchPerson', lang)} (${name})`} onPress={pickAgain} />
      )}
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
});
