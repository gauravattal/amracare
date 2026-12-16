// One route decides what to show from the session: sign in, offline, profile picker or home.
import { t } from '../src/i18n';
import { HomeScreen } from '../src/screens/HomeScreen';
import { OfflineScreen } from '../src/screens/OfflineScreen';
import { ProfilesScreen } from '../src/screens/ProfilesScreen';
import { SignInScreen } from '../src/screens/SignInScreen';
import { useSession } from '../src/session';
import { Busy, Screen } from '../src/ui';

export default function Index() {
  const { state, lang } = useSession();
  switch (state.kind) {
    case 'starting':
      return <Screen><Busy label={t('loading', lang)} /></Screen>;
    case 'signedOut':
    case 'busy':
      return <SignInScreen />;
    case 'offline':
      return <OfflineScreen />;
    case 'ready':
      return state.profile ? <HomeScreen me={state.me} profile={state.profile} /> : <ProfilesScreen me={state.me} />;
  }
}
