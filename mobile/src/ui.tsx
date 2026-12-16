// DEV-015 building blocks: every screen uses these so size, contrast and screen-reader labels stay right.
import type { ReactNode } from 'react';
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { LANG_NAMES, LANGS, t, type Lang } from './i18n';
import { colors, radius, space, TAP } from './theme';

export function Screen({ children }: { children: ReactNode }) {
  return (
    <SafeAreaView style={styles.safe}>
      <ScrollView contentContainerStyle={styles.screen} keyboardShouldPersistTaps="handled">{children}</ScrollView>
    </SafeAreaView>
  );
}

export function Brand({ lang }: { lang: Lang }) {
  return (
    <View style={styles.brand} accessible accessibilityLabel={t('appName', lang)}>
      <View style={styles.logo}><View style={styles.logoArc} /></View>
      <Text style={styles.brandText}>{t('appName', lang)}</Text>
    </View>
  );
}

export function Title({ children }: { children: ReactNode }) {
  return <Text style={styles.title} accessibilityRole="header">{children}</Text>;
}

export function Body({ children, muted }: { children: ReactNode; muted?: boolean }) {
  return <Text style={[styles.body, muted && styles.muted]}>{children}</Text>;
}

export function Notice({ children }: { children: ReactNode }) {
  return <Text style={styles.notice} accessibilityRole="alert" accessibilityLiveRegion="polite">{children}</Text>;
}

export function Button({ label, onPress, kind = 'primary', disabled, hint }: {
  label: string; onPress(): void; kind?: 'primary' | 'secondary'; disabled?: boolean; hint?: string;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ disabled: !!disabled }}
      accessibilityHint={hint}
      disabled={disabled}
      onPress={onPress}
      style={({ pressed }) => [styles.button, kind === 'secondary' && styles.secondary, (pressed || disabled) && styles.pressed]}
    >
      <Text style={[styles.buttonText, kind === 'secondary' && styles.secondaryText]}>{label}</Text>
    </Pressable>
  );
}

export function Busy({ label }: { label: string }) {
  return (
    <View style={styles.busy} accessible accessibilityRole="progressbar" accessibilityLabel={label}>
      <ActivityIndicator color={colors.navy} size="large" />
      <Text style={styles.body}>{label}</Text>
    </View>
  );
}

/** Three choices shown in their own language, so anyone can find theirs. */
export function LanguagePicker({ lang, onChange }: { lang: Lang; onChange(l: Lang): void }) {
  return (
    <View accessibilityRole="radiogroup" accessibilityLabel={t('language', lang)} style={styles.langRow}>
      {LANGS.map((l) => (
        <Pressable
          key={l}
          accessibilityRole="radio"
          accessibilityState={{ checked: l === lang }}
          accessibilityLanguage={l}
          onPress={() => onChange(l)}
          style={[styles.langChip, l === lang && styles.langChipOn]}
        >
          <Text style={[styles.langText, l === lang && styles.langTextOn]}>{LANG_NAMES[l]}</Text>
        </Pressable>
      ))}
    </View>
  );
}

export const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: colors.bg },
  screen: { padding: space.l, gap: space.m, flexGrow: 1 },
  brand: { flexDirection: 'row', alignItems: 'center', gap: space.s, minHeight: TAP },
  logo: { width: 36, height: 36, borderRadius: 8, backgroundColor: colors.navy, alignItems: 'center', justifyContent: 'center' },
  logoArc: { width: 20, height: 10, borderTopLeftRadius: 10, borderTopRightRadius: 10, borderWidth: 3, borderBottomWidth: 0, borderColor: colors.orange, marginTop: 4 },
  brandText: { fontSize: 20, fontWeight: '700', color: colors.navy },
  title: { fontSize: 26, fontWeight: '700', color: colors.navy, lineHeight: 34 },
  body: { fontSize: 17, color: colors.ink, lineHeight: 26 },
  muted: { color: colors.muted },
  notice: { fontSize: 16, color: colors.danger, backgroundColor: colors.dangerBg, padding: space.m, borderRadius: radius, lineHeight: 24 },
  button: { minHeight: TAP + 4, borderRadius: radius, backgroundColor: colors.navy, alignItems: 'center', justifyContent: 'center', paddingHorizontal: space.l, paddingVertical: space.s },
  secondary: { backgroundColor: colors.card, borderWidth: 1, borderColor: colors.navy },
  pressed: { opacity: 0.7 },
  buttonText: { color: colors.white, fontSize: 17, fontWeight: '700', textAlign: 'center' },
  secondaryText: { color: colors.navy },
  busy: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: space.m, paddingVertical: space.xl },
  langRow: { flexDirection: 'row', gap: space.s, flexWrap: 'wrap' },
  langChip: { minHeight: TAP, minWidth: 88, paddingHorizontal: space.m, borderRadius: TAP / 2, borderWidth: 1, borderColor: colors.line, backgroundColor: colors.card, alignItems: 'center', justifyContent: 'center' },
  langChipOn: { backgroundColor: colors.navy, borderColor: colors.navy },
  langText: { fontSize: 16, color: colors.ink },
  langTextOn: { color: colors.white, fontWeight: '700' },
});
