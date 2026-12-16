#!/bin/bash
# DEV-016. Builds the four AmraCare images and pushes them.
# Usage: infra/scripts/build-images.sh <registry> <tag> <domain> [more tags...]
#   e.g. infra/scripts/build-images.sh ghcr.io/gauravattal 3f2a1c9 amracare.in main
# Needs the backend jars first:  (cd backend && ./gradlew bootJar :keycloak-otp:jar)
set -euo pipefail
registry=$1; tag=$2; domain=$3; shift 3
root=$(cd "$(dirname "$0")/../.." && pwd)
for jar in backend/build/libs/amracare-backend.jar backend/keycloak-otp/build/libs/amracare-keycloak-otp.jar; do
  [ -f "$root/$jar" ] || { echo "missing $jar: run (cd backend && ./gradlew bootJar :keycloak-otp:jar)" >&2; exit 1; }
done
build() {  # name, docker build arguments...
  local name=$1; shift
  echo "== $name"
  docker build --pull -t "$registry/amracare-$name:$tag" "$@"
  docker push -q "$registry/amracare-$name:$tag"
  for extra in "${extra_tags[@]}"; do
    docker tag "$registry/amracare-$name:$tag" "$registry/amracare-$name:$extra"
    docker push -q "$registry/amracare-$name:$extra"
  done
}
extra_tags=("$@")
build backend "$root/backend"
build keycloak -f "$root/infra/images/keycloak/Dockerfile" "$root"
build postgres "$root/infra/images/postgres"
build web --build-arg "OIDC_AUTHORITY=https://login.$domain/realms/amracare" "$root/web"
