import { t } from '../i18n';
import { useSession } from '../session';
import { Brand, Button, Notice, Screen } from '../ui';

export function OfflineScreen() {
  const { lang, retry } = useSession();
  return (
    <Screen>
      <Brand lang={lang} />
      <Notice>{t('offline', lang)}</Notice>
      <Button label={t('tryAgain', lang)} onPress={() => void retry()} />
    </Screen>
  );
}
