#!/bin/bash
# DEV-017. Re-tags images built with PUSH=0 and pushes them (after the end-to-end tests passed).
# Usage: infra/scripts/push-images.sh <from-registry> <from-tag> <to-registry> <tag> [more tags...]
set -euo pipefail
from=$1; from_tag=$2; to=$3; shift 3
for name in backend keycloak postgres web; do
  for tag in "$@"; do
    docker tag "$from/amracare-$name:$from_tag" "$to/amracare-$name:$tag"
    docker push -q "$to/amracare-$name:$tag"
  done
done
