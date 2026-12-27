// DEV-045 (handbook 9ac): privacy in the patient app, for every record this number may open. Read the hospital's
// notice in your language; stop or allow service messages and offers as easily as at the desk; ask for a summary of
// your data, a correction, erasure, a nominee, or make a complaint, and see each request's answer (within 90 days).
import { useCallback, useEffect, useState } from 'react';
import { StyleSheet, Text, TextInput, View } from 'react-native';
import { askToDeleteMyLogin, changeMyConsent, getMyPrivacy, newMyDataRequest, type AppPrivacy } from '../api/generated/patient';
import { t, type Key } from '../i18n';
import { useSession } from '../session';
import { colors, radius, space, TAP } from '../theme';
import { Body, Busy, Button, Notice, Screen, Title } from '../ui';

const KINDS = ['ACCESS', 'CORRECTION', 'ERASURE', 'NOMINEE', 'GRIEVANCE'] as const;
type Kind = (typeof KINDS)[number];
const KIND_KEY: Record<Kind, Key> = {
  ACCESS: 'pvAccess', CORRECTION: 'pvCorrection', ERASURE: 'pvErasure', NOMINEE: 'pvNominee', GRIEVANCE: 'pvGrievance',
};

export function PrivacyScreen({ onBack }: { onBack(): void }) {
  const { lang } = useSession();
  const [list, setList] = useState<AppPrivacy[] | null>(null);
  const [failed, setFailed] = useState(false);
  const load = useCallback(async () => {
    setFailed(false);
    try {
      const r = await getMyPrivacy();
      if (r.status !== 200) throw new Error(String(r.status));
      setList(r.data);
    } catch { setFailed(true); }
  }, []);
  useEffect(() => { void load(); }, [load]);

  return (
    <Screen>
      <Title>{t('privacy', lang)}</Title>
      <Body muted>{t('privacyLead', lang)}</Body>
      {failed && <><Notice>{t('privacyFailed', lang)}</Notice><Button kind="secondary" label={t('tryAgain', lang)} onPress={() => void load()} /></>}
      {!list && !failed && <Busy label={t('loading', lang)} />}
      {list?.length === 0 && <Body>{t('privacyNone', lang)}</Body>}
      {list?.map((r) => <RecordPrivacy key={r.privacy.patientId} r={r} onChanged={(x) => setList((l) => l?.map((y) => y.privacy.patientId === x.privacy.patientId ? x : y) ?? null)} />)}
      <DeleteLogin />
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
    </Screen>
  );
}

/** DEV-090: the app stores' rule: the patient can ask from the app for their AmraCare login to be deleted. */
function DeleteLogin() {
  const { lang, signOut } = useSession();
  const [step, setStep] = useState<'idle' | 'confirm' | 'busy' | 'failed'>('idle');
  const ask = async () => {
    setStep('busy');
    try {
      const r = await askToDeleteMyLogin({});
      if (r.status !== 200) throw new Error(String(r.status));
      await signOut('loginDeletionAsked');
    } catch { setStep('failed'); }
  };
  return (
    <View style={s.card}>
      <Text style={s.head} accessibilityRole="header">{t('deleteLogin', lang)}</Text>
      <Body muted>{t('deleteLoginLead', lang)}</Body>
      {step === 'failed' && <Notice>{t('deleteLoginFailed', lang)}</Notice>}
      {step === 'confirm'
        ? <>
            <Notice>{t('deleteLoginSure', lang)}</Notice>
            <Button label={t('deleteLoginYes', lang)} onPress={() => void ask()} />
            <Button kind="secondary" label={t('cancel', lang)} onPress={() => setStep('idle')} />
          </>
        : <Button kind="secondary" disabled={step === 'busy'} label={t('deleteLogin', lang)} onPress={() => setStep('confirm')} />}
    </View>
  );
}

function RecordPrivacy({ r, onChanged }: { r: AppPrivacy; onChanged(x: AppPrivacy): void }) {
  const { lang } = useSession();
  const p = r.privacy;
  const [showNotice, setShowNotice] = useState(false);
  const [kind, setKind] = useState<Kind | null>(null);
  const [details, setDetails] = useState('');
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const state = (purpose: string) => p.consents.find((c) => c.purpose === purpose)?.state ?? 'NONE';
  const messagesOn = state('MESSAGES') !== 'WITHDRAWN';
  const offersOn = state('OFFERS') === 'GIVEN';

  const consent = async (purpose: 'MESSAGES' | 'OFFERS', on: boolean) => {
    setBusy(true); setNote(null);
    try {
      const res = await changeMyConsent(p.patientId, { purpose, action: on ? 'GIVEN' : 'WITHDRAWN' });
      if (res.status !== 200) throw new Error();
      onChanged(res.data as AppPrivacy);
      setNote(t(on ? 'privacyAllowed' : 'privacyStopped', lang));
    } catch { setNote(t('privacyFailed', lang)); }
    finally { setBusy(false); }
  };
  const send = async () => {
    if (!kind || !details.trim()) { setNote(t('privacyWriteDetails', lang)); return; }
    setBusy(true); setNote(null);
    try {
      const res = await newMyDataRequest(p.patientId, { kind, details: details.trim() });
      if (res.status !== 200) throw new Error();
      const again = await getMyPrivacy();
      if (again.status === 200) { const x = again.data.find((y) => y.privacy.patientId === p.patientId); if (x) onChanged(x); }
      setKind(null); setDetails(''); setNote(t('privacyRequestSent', lang));
    } catch { setNote(t('privacyFailed', lang)); }
    finally { setBusy(false); }
  };

  return (
    <View style={s.card} accessible={false}>
      <Text style={s.head} accessibilityRole="header">{`${p.patientName} · ${p.hospital}`}</Text>
      {r.notice ? <>
        <Button kind="secondary" label={t(showNotice ? 'privacyHideNotice' : 'privacyReadNotice', lang)} onPress={() => setShowNotice(!showNotice)} />
        {showNotice && <Text style={s.notice}>{r.notice}</Text>}
      </> : <Body muted>{t('privacyNoNotice', lang)}</Body>}

      <Body>{`${t('privacyMessages', lang)}: ${t(messagesOn ? 'privacyOn' : 'privacyOff', lang)}`}</Body>
      <Button kind="secondary" disabled={busy || p.restricted} label={t(messagesOn ? 'privacyStopMessages' : 'privacyAllowMessages', lang)}
        onPress={() => void consent('MESSAGES', !messagesOn)} />
      <Body>{`${t('privacyOffers', lang)}: ${t(offersOn ? 'privacyOn' : 'privacyOff', lang)}`}</Body>
      <Button kind="secondary" disabled={busy || p.restricted || (!offersOn && p.noticeVersion == null)}
        label={t(offersOn ? 'privacyStopOffers' : 'privacyAllowOffers', lang)} onPress={() => void consent('OFFERS', !offersOn)} />

      <Text style={s.sub} accessibilityRole="header">{t('privacyRequests', lang)}</Text>
      {p.requests.length === 0 && <Body muted>{t('privacyNoRequests', lang)}</Body>}
      {p.requests.map((q) => (
        <Text key={q.id} style={s.req}>{`${t(KIND_KEY[q.kind as Kind], lang)}: ${q.status === 'OPEN'
          ? `${t('privacyWaiting', lang)} ${q.dueOn}` : `${t(q.status === 'DONE' ? 'privacyDone' : 'privacyRefused', lang)}. ${q.response ?? ''}`}`}</Text>
      ))}
      <Body muted>{t('privacyAsk', lang)}</Body>
      <View style={s.kinds}>
        {KINDS.map((k) => (
          <Button key={k} kind={kind === k ? 'primary' : 'secondary'} label={t(KIND_KEY[k], lang)} onPress={() => setKind(k)} />
        ))}
      </View>
      {kind && <>
        <TextInput style={s.input} multiline value={details} onChangeText={setDetails} maxLength={2000}
          accessibilityLabel={t('privacyDetails', lang)} placeholder={t('privacyDetails', lang)} placeholderTextColor={colors.muted} />
        <Button disabled={busy} label={t('privacySend', lang)} onPress={() => void send()} />
      </>}
      {note && <Notice>{note}</Notice>}
      {p.officerName && <Body muted>{`${t('privacyOfficer', lang)}: ${p.officerName}, ${p.officerPhone ?? ''}, ${p.officerEmail ?? ''}`}</Body>}
    </View>
  );
}

const s = StyleSheet.create({
  card: { padding: space.m, backgroundColor: colors.card, borderRadius: radius, borderWidth: 1, borderColor: colors.line, gap: space.s },
  head: { fontSize: 18, fontWeight: '700', color: colors.navy },
  sub: { fontSize: 16, fontWeight: '700', color: colors.navy, marginTop: space.s },
  notice: { fontSize: 15, lineHeight: 22, color: colors.navy },
  req: { fontSize: 15, color: colors.navy },
  kinds: { gap: space.xs },
  input: { minHeight: TAP * 2, borderWidth: 1, borderColor: colors.line, borderRadius: radius, padding: space.s, fontSize: 16, color: colors.navy, textAlignVertical: 'top' },
});
