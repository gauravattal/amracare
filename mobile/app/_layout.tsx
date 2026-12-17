import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import * as WebBrowser from 'expo-web-browser';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { showWhileOpen } from '../src/push';
import { SessionProvider } from '../src/session';

// Closes the login browser tab when Keycloak sends the user back to in.amracare.patient:/callback.
WebBrowser.maybeCompleteAuthSession();
// DEV-026A: a hospital message that arrives while the app is open still shows as a banner.
showWhileOpen();

export default function RootLayout() {
  return (
    <SafeAreaProvider>
      <SessionProvider>
        <StatusBar style="dark" />
        <Stack screenOptions={{ headerShown: false, animation: 'fade' }} />
      </SessionProvider>
    </SafeAreaProvider>
  );
}
