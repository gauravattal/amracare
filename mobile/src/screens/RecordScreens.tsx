// DEV-090: the record of the chosen person in the patient app. Visits (with what the doctor signed for the patient,
// the prescription in force with "Open the prescription", tests: waiting, with the doctor, or ready to open, and the
// visit's vitals); Prescriptions and Reports are the visits that have them; Bills with what is due and Pay by UPI,
// which opens the phone's UPI app; the bill shows paid once the bank confirms ("Check payment").
import { useCallback, useEffect, useState } from 'react';
import { Linking, Pressable, StyleSheet, Text, View } from 'react-native';
import { ApiProblem } from '../api/client';
import {
  askForRefill, cancelMyRefill, myBill, myBills, myRefills, myVisit, myVisits, payMyBillByUpi,
  type AppBill, type AppBillDetail, type AppLabTest, type AppVisit, type AppVisitDetail, type Profile, type Refill,
} from '../api/generated/patient';
import { openDocument } from '../files';
import { t, type Key, type Lang } from '../i18n';
import { useSession } from '../session';
import { colors, radius, space, TAP } from '../theme';
import { Body, Busy, Button, Notice, Screen, Title } from '../ui';

const LOCALE: Record<Lang, string> = { en: 'en-IN', mr: 'mr-IN', hi: 'hi-IN' };
export function day(iso: string, lang: Lang): string {
  try { return new Date(iso).toLocaleDateString(LOCALE[lang], { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'Asia/Kolkata' }); }
  catch { return iso.slice(0, 10); }
}
const FREQ: Record<string, Key> = { OD: 'fqOD', BD: 'fqBD', TDS: 'fqTDS', QID: 'fqQID', HS: 'fqHS', SOS: 'fqSOS', STAT: 'fqSTAT', WEEKLY: 'fqWeekly' };
const TIMING: Record<string, Key> = { AFTER_FOOD: 'tmAfter', BEFORE_FOOD: 'tmBefore', ANY: 'tmAny' };
const REFILL: Record<Refill['state'], Key> = {
  REQUESTED: 'rfRequested', APPROVED: 'rfApproved', DECLINED: 'rfDeclined', READY: 'rfReady', COLLECTED: 'rfCollected', CANCELLED: 'rfCancelled',
};
const OPEN_REFILL = new Set<Refill['state']>(['REQUESTED', 'APPROVED', 'READY']);
const LAB: Record<AppLabTest['state'], Key> = { WAITING: 'labWaiting', WITH_DOCTOR: 'labWithDoctor', READY: 'labReady', CANCELLED: 'labCancelled' };

export type RecordView = 'visits' | 'prescriptions' | 'reports';

function Card({ label, onPress, children }: { label: string; onPress?(): void; children: React.ReactNode }) {
  if (!onPress) return <View style={s.card} accessible accessibilityLabel={label}>{children}</View>;
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} onPress={onPress} style={({ pressed }) => [s.card, pressed && s.pressed]}>
      {children}
    </Pressable>
  );
}

function useLoad<T>(load: () => Promise<{ status: number; data: unknown }>) {
  const [data, setData] = useState<T | null>(null);
  const [failed, setFailed] = useState(false);
  const run = useCallback(async () => {
    setFailed(false);
    try { const r = await load(); if (r.status !== 200) throw new Error(String(r.status)); setData(r.data as T); }
    catch { setFailed(true); }
  }, [load]);
  useEffect(() => { void run(); }, [run]);
  return { data, failed, reload: run };
}

export function VisitsScreen({ profile, view, onBack }: { profile: Profile; view: RecordView; onBack(): void }) {
  const { lang } = useSession();
  const [open, setOpen] = useState<string | null>(null);
  const load = useCallback(() => myVisits(profile.id), [profile.id]);
  const { data, failed, reload } = useLoad<AppVisit[]>(load);
  if (open) return <VisitScreen profile={profile} visitId={open} onBack={() => setOpen(null)} />;
  const list = (data ?? []).filter((v) => view === 'visits' || (view === 'prescriptions' ? v.prescription : v.tests > 0));
  const title: Key = view === 'visits' ? 'visits' : view === 'prescriptions' ? 'prescriptions' : 'reports';
  return (
    <Screen>
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
      <Title>{t(title, lang)}</Title>
      {failed && <><Notice>{t('recordFailed', lang)}</Notice><Button label={t('tryAgain', lang)} onPress={() => void reload()} /></>}
      {!failed && data === null && <Busy label={t('loading', lang)} />}
      {data !== null && list.length === 0 && <Body>{t(view === 'visits' ? 'noVisits' : view === 'prescriptions' ? 'noPrescriptions' : 'noReports', lang)}</Body>}
      <View style={s.list}>
        {list.map((v) => {
          const lines = [day(v.at, lang), `${v.hospital}, ${v.branch}`, v.doctorName ?? '', v.diagnosis ?? ''].filter(Boolean);
          return (
            <Card key={v.id} label={lines.join(', ')} onPress={() => setOpen(v.id)}>
              <Text style={s.head}>{day(v.at, lang)}</Text>
              <Text style={s.sub}>{`${v.hospital}, ${v.branch}`}</Text>
              {v.doctorName && <Text style={s.text}>{v.doctorName}</Text>}
              {v.diagnosis && <Text style={s.text}>{v.diagnosis}</Text>}
            </Card>
          );
        })}
      </View>
    </Screen>
  );
}

export function VisitScreen({ profile, visitId, onBack }: { profile: Profile; visitId: string; onBack(): void }) {
  const { lang } = useSession();
  const load = useCallback(() => myVisit(profile.id, visitId), [profile.id, visitId]);
  const { data, failed, reload } = useLoad<AppVisitDetail>(load);
  const [fileError, setFileError] = useState<string | null>(null);
  const open = async (path: string, name: string, type: string) => {
    setFileError(null);
    try { await openDocument(path, name, type); } catch { setFileError(t('fileFailed', lang)); }
  };
  return (
    <Screen>
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
      {failed && <><Notice>{t('recordFailed', lang)}</Notice><Button label={t('tryAgain', lang)} onPress={() => void reload()} /></>}
      {!failed && data === null && <Busy label={t('loading', lang)} />}
      {data && (
        <>
          <Title>{`${t('visitOn', lang)} ${day(data.visit.at, lang)}`}</Title>
          <Body muted>{[`${data.visit.hospital}, ${data.visit.branch}`, data.visit.doctorName].filter(Boolean).join(' · ')}</Body>
          {fileError && <Notice>{fileError}</Notice>}
          <Text style={s.section} accessibilityRole="header">{t('doctorNote', lang)}</Text>
          {data.note ? (
            <Card label={t('doctorNote', lang)}>
              {data.note.complaint && <Text style={s.text}>{`${t('complaint', lang)}: ${data.note.complaint}`}</Text>}
              {data.note.diagnosis && <Text style={s.text}>{`${t('diagnosis', lang)}: ${data.note.diagnosis}`}</Text>}
              {data.note.advice && <Text style={s.text}>{`${t('advice', lang)}: ${data.note.advice}`}</Text>}
              {data.note.followUp && <Text style={s.text}>{`${t('followUp', lang)}: ${data.note.followUp}`}</Text>}
              <Text style={s.sub}>{`${t('signedBy', lang)} ${data.note.signedBy}`}</Text>
            </Card>
          ) : <Body muted>{t('noNote', lang)}</Body>}
          <Text style={s.section} accessibilityRole="header">{t('prescriptions', lang)}</Text>
          {data.prescription ? (
            <>
              {data.prescription.medicines.map((m, i) => {
                const how = [m.dose != null ? `${m.dose} ${m.doseUnit ?? ''}`.trim() : '', m.frequency ? t(FREQ[m.frequency] ?? 'fqOD', lang) : '',
                  m.days ? `${m.days} ${t('days', lang)}` : '', m.timing ? t(TIMING[m.timing] ?? 'tmAny', lang) : ''].filter(Boolean).join(' · ');
                return (
                  <Card key={i} label={[m.name, how, m.instructions ?? ''].filter(Boolean).join(', ')}>
                    <Text style={s.head}>{m.name}</Text>
                    <Text style={s.text}>{how}</Text>
                    {m.instructions && <Text style={s.sub}>{m.instructions}</Text>}
                  </Card>
                );
              })}
              {data.prescription.pdfReady
                ? <Button label={t('openPrescription', lang)} onPress={() => void open(`/api/patient/records/${profile.id}/prescriptions/${data.prescription!.id}/pdf`, 'prescription.pdf', 'application/pdf')} />
                : <Body muted>{t('pdfNotReady', lang)}</Body>}
              <RefillBox profile={profile} prescriptionId={data.prescription.id} />
            </>
          ) : <Body muted>{t('noPrescription', lang)}</Body>}
          {data.tests.length > 0 && <Text style={s.section} accessibilityRole="header">{t('reports', lang)}</Text>}
          {data.tests.map((x) => (
            <Card key={x.id} label={[x.name, t(LAB[x.state], lang), x.summary ?? '', x.doctorComment ?? ''].filter(Boolean).join(', ')}>
              <Text style={s.head}>{x.name}</Text>
              <Text style={x.abnormal ? s.warn : s.sub}>{t(LAB[x.state], lang)}{x.abnormal ? ` · ${t('outOfRange', lang)}` : ''}</Text>
              {x.summary && <Text style={s.text}>{x.summary}</Text>}
              {x.doctorComment && <Text style={s.text}>{`${t('doctorSays', lang)}: ${x.doctorComment}`}</Text>}
              {x.state === 'READY' && x.resultId && (
                <Button kind="secondary" label={`${t('openReport', lang)}: ${x.name}`}
                  onPress={() => void open(`/api/patient/records/${profile.id}/lab-results/${x.resultId}/file`, 'report.pdf', 'application/pdf')} />
              )}
            </Card>
          ))}
          {data.vitals.length > 0 && <Text style={s.section} accessibilityRole="header">{t('vitals', lang)}</Text>}
          {data.vitals.map((v, i) => {
            const parts = [v.systolic && v.diastolic ? `${t('bp', lang)} ${v.systolic}/${v.diastolic}` : '', v.pulse ? `${t('pulse', lang)} ${v.pulse}` : '',
              v.spo2 ? `SpO₂ ${v.spo2}%` : '', v.temperatureC ? `${v.temperatureC} °C` : '', v.weightKg ? `${v.weightKg} kg` : '',
              v.glucoseMgDl ? `${t('sugar', lang)} ${v.glucoseMgDl} mg/dL` : ''].filter(Boolean);
            return <Card key={i} label={parts.join(', ')}><Text style={s.text}>{parts.join(' · ')}</Text></Card>;
          })}
        </>
      )}
    </Screen>
  );
}

/** DEV-091: ask for a refill of this prescription and follow it: asked, approved or declined (with why), ready, collected. */
export function RefillBox({ profile, prescriptionId }: { profile: Profile; prescriptionId: string }) {
  const { lang } = useSession();
  const load = useCallback(() => myRefills(profile.id), [profile.id]);
  const { data, reload } = useLoad<Refill[]>(load);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const latest = (data ?? []).find((r) => r.prescriptionId === prescriptionId);
  const act = async (p: () => Promise<unknown>) => {
    setBusy(true); setNotice(null);
    try { await p(); await reload(); }
    catch (e) {
      const code = e instanceof ApiProblem ? e.code : '';
      setNotice(t(code === 'rx-too-old' ? 'rfTooOld' : code === 'refill-open' ? 'rfAlreadyOpen' : 'recordFailed', lang));
    } finally { setBusy(false); }
  };
  if (data === null) return null;
  const decline = latest?.steps.find((x) => x.state === 'DECLINED');
  return (
    <View style={s.card} accessible={false}>
      <Text style={s.head} accessibilityRole="header">{t('rfTitle', lang)}</Text>
      {notice && <Notice>{notice}</Notice>}
      {latest && (
        <>
          <Text style={latest.state === 'READY' ? s.warn : s.text}>{`${t(REFILL[latest.state], lang)} · ${day(latest.steps[latest.steps.length - 1].at, lang)}`}</Text>
          {latest.state === 'READY' && <Text style={s.text}>{`${t('rfCollectAt', lang)} ${latest.branch}`}</Text>}
          {decline?.text && <Text style={s.text}>{`${t('doctorSays', lang)}: ${decline.text}`}</Text>}
        </>
      )}
      {latest?.state === 'REQUESTED' && <Button kind="secondary" disabled={busy} label={t('rfCancel', lang)} onPress={() => void act(() => cancelMyRefill(profile.id, latest.id))} />}
      {(!latest || !OPEN_REFILL.has(latest.state)) && (
        <Button disabled={busy} label={t('rfAsk', lang)} hint={t('rfAskHint', lang)} onPress={() => void act(() => askForRefill(profile.id, prescriptionId, {}))} />
      )}
    </View>
  );
}

export function BillsScreen({ profile, onBack }: { profile: Profile; onBack(): void }) {
  const { lang } = useSession();
  const [open, setOpen] = useState<string | null>(null);
  const load = useCallback(() => myBills(profile.id), [profile.id]);
  const { data, failed, reload } = useLoad<AppBill[]>(load);
  if (open) return <BillScreen profile={profile} billId={open} onBack={() => { setOpen(null); void reload(); }} />;
  return (
    <Screen>
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
      <Title>{t('bills', lang)}</Title>
      {failed && <><Notice>{t('recordFailed', lang)}</Notice><Button label={t('tryAgain', lang)} onPress={() => void reload()} /></>}
      {!failed && data === null && <Busy label={t('loading', lang)} />}
      {data !== null && data.length === 0 && <Body>{t('noBills', lang)}</Body>}
      <View style={s.list}>
        {(data ?? []).map((b) => {
          const state = b.status === 'CANCELLED' ? t('cancelled', lang) : b.due === '0.00' ? t('paid', lang) : `${t('due', lang)} ₹${b.due}`;
          return (
            <Card key={b.id} label={[b.number, day(b.finalisedAt, lang), `₹${b.payable}`, state].join(', ')} onPress={() => setOpen(b.id)}>
              <Text style={s.head}>{`${b.number} · ₹${b.payable}`}</Text>
              <Text style={s.sub}>{`${day(b.finalisedAt, lang)} · ${b.where}`}</Text>
              <Text style={b.due !== '0.00' && b.status !== 'CANCELLED' ? s.warn : s.text}>{state}</Text>
            </Card>
          );
        })}
      </View>
    </Screen>
  );
}

export function BillScreen({ profile, billId, onBack }: { profile: Profile; billId: string; onBack(): void }) {
  const { lang } = useSession();
  const load = useCallback(() => myBill(profile.id, billId), [profile.id, billId]);
  const { data, failed, reload } = useLoad<AppBillDetail>(load);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const pay = async () => {
    setBusy(true); setNotice(null);
    try {
      const r = await payMyBillByUpi(profile.id, billId);
      if (r.status !== 200 || !r.data.upiLink) throw new Error('no-link');
      await Linking.openURL(r.data.upiLink);
      setNotice(t('upiOpened', lang));
      void reload();
    } catch (e) {
      setNotice(e instanceof ApiProblem && e.code === 'upi-pending' ? t('upiWaiting', lang) : t('upiFailed', lang));
    } finally { setBusy(false); }
  };
  const b = data?.bill;
  return (
    <Screen>
      <Button kind="secondary" label={t('back', lang)} onPress={onBack} />
      {failed && <><Notice>{t('recordFailed', lang)}</Notice><Button label={t('tryAgain', lang)} onPress={() => void reload()} /></>}
      {!failed && data === null && <Busy label={t('loading', lang)} />}
      {data && b && (
        <>
          <Title>{`${t('bill', lang)} ${b.number}`}</Title>
          <Body muted>{`${day(b.finalisedAt, lang)} · ${b.where}`}</Body>
          {notice && <Notice>{notice}</Notice>}
          {data.lines.map((l, i) => (
            <View key={i} style={s.row} accessible accessibilityLabel={`${l.description}, ${l.qty}, ₹${l.amount}`}>
              <Text style={[s.text, s.grow]}>{l.qty > 1 ? `${l.description} × ${l.qty}` : l.description}</Text>
              <Text style={s.text}>{`₹${l.amount}`}</Text>
            </View>
          ))}
          <View style={s.totals}>
            <Text style={s.head}>{`${t('total', lang)} ₹${b.payable}`}</Text>
            {b.credited !== '0.00' && <Text style={s.text}>{`${t('discount', lang)} ₹${b.credited}`}</Text>}
            <Text style={s.text}>{`${t('paid', lang)} ₹${b.paid}`}</Text>
            {b.status === 'CANCELLED' ? <Text style={s.text}>{t('cancelled', lang)}</Text>
              : <Text style={b.due !== '0.00' ? s.warn : s.text}>{b.due !== '0.00' ? `${t('due', lang)} ₹${b.due}` : t('fullyPaid', lang)}</Text>}
          </View>
          {data.payments.map((p, i) => (
            <Text key={i} style={s.sub}>{`${p.status === 'PENDING' ? t('waitingBank', lang) : p.receipt ?? ''} · ${p.method} · ₹${p.amount}${p.paidAt ? ` · ${day(p.paidAt, lang)}` : ''}`}</Text>
          ))}
          {b.status === 'FINAL' && b.due !== '0.00' && !b.upiWaiting && (
            <Button label={`${t('payByUpi', lang)} ₹${b.due}`} onPress={() => void pay()} disabled={busy} hint={t('payHint', lang)} />
          )}
          {b.upiWaiting && <Button kind="secondary" label={t('checkPayment', lang)} onPress={() => void reload()} />}
        </>
      )}
    </Screen>
  );
}

const s = StyleSheet.create({
  list: { gap: space.s },
  card: { minHeight: TAP, padding: space.m, backgroundColor: colors.card, borderRadius: radius, borderWidth: 1, borderColor: colors.line, gap: space.xs },
  pressed: { opacity: 0.7 },
  head: { fontSize: 17, fontWeight: '700', color: colors.navy },
  sub: { fontSize: 15, color: colors.muted },
  text: { fontSize: 17, color: colors.ink, lineHeight: 24 },
  warn: { fontSize: 17, color: colors.danger, fontWeight: '700' },
  section: { fontSize: 19, fontWeight: '700', color: colors.ink, marginTop: space.m },
  row: { flexDirection: 'row', gap: space.s, paddingVertical: space.xs, borderBottomWidth: 1, borderBottomColor: colors.line },
  grow: { flex: 1 },
  totals: { gap: space.xs, paddingVertical: space.s },
});
