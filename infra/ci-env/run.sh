#!/bin/bash
# DEV-017: the CI test environment (compose.yaml next to this file).
# Usage: infra/ci-env/run.sh up | seed | check | test | logs | down | all
#   IMAGE_REGISTRY / IMAGE_TAG: which images (default: localhost/amracare-*:ci, as built by build-images.sh)
#   DOMAIN: the addresses the images were built for (default amracare.in). app., api. and login.<DOMAIN> must
#   point at 127.0.0.1 on this machine (CI adds them to /etc/hosts; run.sh hosts does it for you with sudo).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
export IMAGE_REGISTRY=${IMAGE_REGISTRY:-localhost} IMAGE_TAG=${IMAGE_TAG:-ci} DOMAIN=${DOMAIN:-amracare.in}
dc() { docker compose -f "$here/compose.yaml" "$@"; }
step() { echo; echo "=== $(date +%T) $*"; }

hosts() {
  grep -q "app.$DOMAIN" /etc/hosts || echo "127.0.0.1 app.$DOMAIN api.$DOMAIN login.$DOMAIN" | sudo tee -a /etc/hosts >/dev/null
}

up() {
  step "start the stack ($IMAGE_REGISTRY/*:$IMAGE_TAG for $DOMAIN)"
  mkdir -p "$here/.work" && chmod 0777 "$here/.work"   # the backend container (user 10001) writes the seed export here
  python3 "$root/infra/keycloak/make-realm.py" --web-host "app.$DOMAIN" --backend-secret ci-keycloak-backend-secret-0123456789 --out "$here/.work/realm.json"
  # Same Traefik rules as production, rendered with test settings.
  python3 - "$root" "$here/.work/dynamic.yml" <<'PY'
import sys, re
src = open(sys.argv[1] + "/infra/ansible/roles/appserver/templates/traefik-dynamic.yml.j2").read()
src = re.sub(r"\{\{ 'true' if tls_mode == 'acme' else 'false' \}\}", "false", src)
assert "{{" not in src, "unrendered template value in traefik-dynamic.yml.j2"
open(sys.argv[2], "w").write(src)
PY
  dc up -d --wait --wait-timeout 300
}

seed() {
  step "seed the demo hospital (5000 made-up patients, staff and patient logins)"
  dc run --rm --no-deps --label traefik.enable=false -e AMRACARE_SEED_RUN=true -e SERVER_PORT=0 -e MANAGEMENT_SERVER_PORT=0 backend
  n=$(dc exec -T postgres psql -U postgres -d amracare -Atc \
      "SELECT count(*) FROM patient WHERE tenant_id = '0193b7a0-0000-7000-8000-0000000d0001'")
  echo "patients in the demo hospital: $n"
  [ "$n" = 5000 ] || { echo "expected 5000 patients" >&2; exit 1; }
}

check() {
  step "smoke test from outside (same script as for the real servers)"
  "$root/infra/scripts/smoke-test.sh" "$DOMAIN" "" --insecure
}

e2e() {
  step "end-to-end tests (qa/e2e)"
  (cd "$root/qa/e2e" && DOMAIN=$DOMAIN SEED_EXPORT="$here/.work/seed.json" pnpm exec playwright test)
}

logs() { mkdir -p "$here/.work/logs"; for s in $(dc ps -a --services); do dc logs --no-color "$s" > "$here/.work/logs/$s.log" 2>&1 || true; done; }
down() { dc down -v --remove-orphans; }
all() { hosts; up; seed; check; e2e; }

case "${1:-all}" in
  up) up ;; seed) seed ;; check) check ;; test) e2e ;; logs) logs ;; down) down ;; hosts) hosts ;; all) all ;;
  *) echo "usage: $0 up|seed|check|test|logs|down|hosts|all" >&2; exit 2 ;;
esac
