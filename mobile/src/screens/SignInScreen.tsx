import { View } from 'react-native';
import { t } from '../i18n';
import { useSession } from '../session';
import { Body, Brand, Busy, Button, LanguagePicker, Notice, Screen, Title } from '../ui';

export function SignInScreen() {
  const { state, lang, setLang, signIn } = useSession();
  const notice = state.kind === 'signedOut' ? state.notice : undefined;
  return (
    <Screen>
      <Brand lang={lang} />
      <Title>{t('welcome', lang)}</Title>
      <Body muted>{t('welcomeLead', lang)}</Body>
      {notice && <Notice>{t(notice, lang)}</Notice>}
      {state.kind === 'busy'
        ? <Busy label={t('signingIn', lang)} />
        : <Button label={t('signIn', lang)} onPress={() => void signIn()} />}
      <View style={{ flexGrow: 1 }} />
      <Body muted>{t('language', lang)}</Body>
      <LanguagePicker lang={lang} onChange={setLang} />
    </Screen>
  );
}
