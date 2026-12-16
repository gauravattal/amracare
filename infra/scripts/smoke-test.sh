#!/bin/bash
# DEV-016. Checks a running AmraCare from the outside, the way a browser or the phone app reaches it.
# Usage: infra/scripts/smoke-test.sh <domain> [server-ip] [--insecure]
#   production:  infra/scripts/smoke-test.sh amracare.in
#   test:        infra/scripts/smoke-test.sh amracare.test 172.30.0.11 --insecure
set -uo pipefail
domain=$1; ip=${2:-}; insecure=${3:-}
web=app.$domain; api=api.$domain; login=login.$domain
opts=(-s --max-time 20)
[ -n "$ip" ] && opts+=(--resolve "$web:443:$ip" --resolve "$api:443:$ip" --resolve "$login:443:$ip" --resolve "$web:80:$ip")
[ "$insecure" = --insecure ] && opts+=(-k)
fails=0
check() {  # description, command...
  local what=$1; shift
  if "$@"; then echo "ok   $what"; else echo "FAIL $what"; fails=$((fails + 1)); fi
}
status() { curl "${opts[@]}" -o /dev/null -w '%{http_code}' "$1"; }

check "web app loads"                       test "$(status "https://$web/")" = 200
check "a screen path loads the app"         test "$(status "https://$web/pharmacy")" = 200
check "http redirects to https"             bash -c "[[ \$(curl ${opts[*]} -o /dev/null -w '%{http_code} %{redirect_url}' http://$web/) =~ ^30[178]\ https:// ]]"
check "HSTS header"                         bash -c "grep -qi '^strict-transport-security: max-age=31536000' <<<\"\$(curl ${opts[*]} -D - -o /dev/null https://$web/ | tr -d '\r')\""
check "Content-Security-Policy header"      bash -c "grep -qi \"^content-security-policy: default-src 'self'\" <<<\"\$(curl ${opts[*]} -D - -o /dev/null https://$web/ | tr -d '\r')\""
check "PWA manifest"                        test "$(status "https://$web/manifest.webmanifest")" = 200
check "API asks for a login (web address)"  bash -c "curl ${opts[*]} -D - -o /dev/null https://$web/api/me | tr -d '\r' | grep -qi '^www-authenticate: Bearer'"
check "API answers 401 (phone app address)" test "$(status "https://$api/api/patient/me")" = 401
check "/internal is not reachable (api)"    test "$(status "https://$api/internal/notifications/otp")" = 404
check "/internal on web gives the app, not the backend" bash -c "curl ${opts[*]} https://$web/internal/notifications/otp | grep -q '<div id=\"root\">'"
check "/actuator is not reachable"          test "$(status "https://$api/actuator/health")" = 404
check "login discovery has the public issuer" bash -c "curl ${opts[*]} https://$login/realms/amracare/.well-known/openid-configuration | grep -q '\"issuer\":\"https://$login/realms/amracare\"'"
check "login page loads"                    bash -c "curl ${opts[*]} 'https://$login/realms/amracare/protocol/openid-connect/auth?client_id=amracare-web&response_type=code&scope=openid&redirect_uri=https://$web/callback&code_challenge=x0123456789012345678901234567890123456789ab&code_challenge_method=S256' | grep -qi '<form'"
check "Keycloak admin console is not public" test "$(status "https://$login/admin/")" = 404
check "master realm is not public"          test "$(status "https://$login/realms/master/.well-known/openid-configuration")" = 404
check "unknown login redirect is refused"   bash -c "! curl ${opts[*]} 'https://$login/realms/amracare/protocol/openid-connect/auth?client_id=amracare-web&response_type=code&scope=openid&redirect_uri=https://evil.example/cb' | grep -qi '<form'"
if command -v openssl >/dev/null; then
  target=${ip:-$web}
  check "TLS 1.1 refused"                   bash -c "! openssl s_client -connect $target:443 -servername $web -tls1_1 </dev/null >/dev/null 2>&1"
  check "TLS 1.2 accepted"                  bash -c "openssl s_client -connect $target:443 -servername $web -tls1_2 </dev/null >/dev/null 2>&1"
fi
echo "smoke test: $fails failure(s)"
exit $((fails > 0))
