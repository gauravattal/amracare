// Keycloak sends the browser back to in.amracare.patient:/callback; expo-auth-session reads the code from it.
// If the system also opens this route, go home.
import { Redirect } from 'expo-router';
export default function Callback() { return <Redirect href="/" />; }
