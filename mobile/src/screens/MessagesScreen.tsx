// DEV-026A: messages from hospitals to the signed-in number (GET /api/patient/messages), newest first.
// Opening the screen marks nothing; tapping a new message marks it read, and "Mark all as read" marks the rest.
// DEV-032: a message with a link (a prescription PDF) gets an "Open the document" button, which opens it in the browser.
import { useCallback, useEffect, useState } from 'react';
import { Linking, Pressable, StyleSheet, Text, View } from 'react-native';
import { getPatientMessages, markAllPatientMessagesRead, markPatientMessageRead, type Message } from '../api/generated/patient';
import { t, type Lang } from '../i18n';
import { setAppBadge } from '../push';
import { useSession } from '../session';
import { colors, radius, space, TAP } from '../theme';
import { Body, Busy, Button, Notice, Screen, Title } from '../ui';

const LOCALE: Record<Lang, string> = { en: 'en-IN', mr: 'mr-IN', hi: 'hi-IN' };

/** The first web link in a message, if any (DEV-032: prescription PDFs). */
export function firstLink(body: string): string | null {
  const m = body.match(/https?:\/\/[^\s]+/);
  return m ? m[0].replace(/[).,]+$/, '') : null;
}

export function when(iso: string, lang: Lang): string {
  const d = new Date(iso);
  try {
    return d.toLocaleString(LOCALE[lang], { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit', timeZone: 'Asia/Kolkata' });
  } catch {
    return d.toISOString().slice(0, 16).replace('T', ' ');
  }
}

export function MessagesScreen({ onBack }: { onBack(): void }) {
  const { lang } = useSession();
  const [list, setList] = useState<Message[] | null>(null);
  const [failed, setFailed] = useState(false);

  const load = useCallback(async () => {
    setFailed(false);
    try {
      const r = await getPatientMessages();
      if (r.status !== 200) throw new Error(String(r.status));
      setList(r.data.messages);
      void setAppBadge(r.data.unread ?? 0);
    } catch {
      setFailed(true);
    }
  }, []);

  useEffect(() => { void load(); }, [load]);

  const unread = (list ?? []).filter((m) => !m.readAt).length;

  async function read(m: Message) {
    if (m.readAt) return;
    const now = new Date().toISOString();
    setList((l) => l?.map((x) => (x.id === m.id ? { ...x, readAt: now } : x)) ?? null);
    try { await markPatientMessageRead(m.id); } catch { /* shown read now; the server catches up next time */ }
  }

  async function readAll() {
    const now = new Date().toISOString();
    setList((l) => l?.map((x) => ({ ...x, readAt: x.readAt ?? now })) ?? null);
    void setAppBadge(0);
    try { await markAllPatientMessagesRead(); } catch { /* as above */ }
  }

  return (
    <Screen>
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
      <Title>{t('messages', lang)}</Title>
      <Body muted>{t('messagesLead', lang)}</Body>
      {failed && (
        <>
          <Notice>{t('messagesFailed', lang)}</Notice>
          <Button label={t('tryAgain', lang)} onPress={() => void load()} />
        </>
      )}
      {!failed && list === null && <Busy label={t('loading', lang)} />}
      {list !== null && list.length === 0 && <Body>{t('noMessages', lang)}</Body>}
      {unread > 0 && <Button kind="secondary" label={t('markAllRead', lang)} onPress={() => void readAll()} />}
      <View style={s.list}>
        {(list ?? []).map((m) => {
          const link = firstLink(m.body);
          return (
          <View key={m.id} style={s.item}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={[m.readAt ? '' : t('newMessage', lang), m.hospital, when(m.createdAt, lang), m.body].filter(Boolean).join(', ')}
            onPress={() => void read(m)}
            style={[s.card, !m.readAt && s.unread]}
          >
            <View style={s.head}>
              <Text style={s.hospital}>{m.hospital}</Text>
              {!m.readAt && <Text style={s.badge}>{t('newMessage', lang)}</Text>}
            </View>
            <Text style={s.when}>{when(m.createdAt, lang)}</Text>
            <Text style={s.body}>{m.body}</Text>
          </Pressable>
          {link && <Button kind="secondary" label={t('openDocument', lang)} onPress={() => { void read(m); void Linking.openURL(link); }} />}
          </View>
          );
        })}
      </View>
    </Screen>
  );
}

const s = StyleSheet.create({
  list: { gap: space.s },
  item: { gap: space.xs },
  card: { minHeight: TAP, padding: space.m, backgroundColor: colors.card, borderRadius: radius, borderWidth: 1, borderColor: colors.line, gap: space.xs },
  unread: { borderLeftWidth: 4, borderLeftColor: colors.orange },
  head: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: space.s },
  hospital: { flex: 1, fontSize: 17, fontWeight: '700', color: colors.navy },
  badge: { fontSize: 14, fontWeight: '700', color: colors.white, backgroundColor: colors.navy, paddingHorizontal: space.s, paddingVertical: 2, borderRadius: 10, overflow: 'hidden' },
  when: { fontSize: 14, color: colors.muted },
  body: { fontSize: 17, color: colors.ink, lineHeight: 25 },
});
