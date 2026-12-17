import { Pressable, StyleSheet, Text, View } from 'react-native';
import type { PatientMeResponse } from '../api/generated/patient';
import { t } from '../i18n';
import { profileDetail, sortProfiles } from '../profiles';
import { useSession } from '../session';
import { colors, radius, space, TAP } from '../theme';
import { Body, Brand, Button, Screen, Title } from '../ui';

export function ProfilesScreen({ me }: { me: PatientMeResponse }) {
  const { lang, chooseProfile, signOut } = useSession();
  return (
    <Screen>
      <Brand lang={lang} />
      <Title>{t('whoIsThisFor', lang)}</Title>
      <Body muted>{t('whoLead', lang)}</Body>
      <View style={s.list}>
        {sortProfiles(me.profiles).map((p) => {
          const name = p.name || t('noName', lang);
          const detail = profileDetail(p);
          return (
            <Pressable
              key={p.id}
              accessibilityRole="button"
              accessibilityLabel={[name, p.self ? t('you', lang) : '', p.access === 'GUARDIAN' ? t('asGuardian', lang) : '', detail]
                .filter(Boolean).join(', ')}
              onPress={() => void chooseProfile(p.id)}
              style={({ pressed }) => [s.row, pressed && s.pressed]}
            >
              <View style={s.avatar}><Text style={s.avatarText}>{(p.name || '?').slice(0, 1).toUpperCase()}</Text></View>
              <View style={s.rowText}>
                <Text style={s.name}>{name}</Text>
                {p.self && <Text style={s.tag}>{t('you', lang)}</Text>}
                {p.access === 'GUARDIAN' && <Text style={s.tag}>{t('asGuardian', lang)}</Text>}
                {detail !== '' && <Text style={s.tag}>{detail}</Text>}
              </View>
            </Pressable>
          );
        })}
      </View>
      <Button kind="secondary" label={t('signOut', lang)} onPress={() => void signOut()} />
    </Screen>
  );
}

const s = StyleSheet.create({
  list: { gap: space.s },
  row: { flexDirection: 'row', alignItems: 'center', gap: space.m, minHeight: TAP + 16, padding: space.m, backgroundColor: colors.card, borderRadius: radius, borderWidth: 1, borderColor: colors.line },
  pressed: { opacity: 0.7 },
  avatar: { width: 44, height: 44, borderRadius: 22, backgroundColor: colors.navy, alignItems: 'center', justifyContent: 'center' },
  avatarText: { color: colors.white, fontSize: 18, fontWeight: '700' },
  rowText: { flex: 1 },
  name: { fontSize: 18, fontWeight: '600', color: colors.ink },
  tag: { fontSize: 15, color: colors.muted },
});
