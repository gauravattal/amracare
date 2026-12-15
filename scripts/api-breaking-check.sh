#!/usr/bin/env bash
# DEV-013: fails when api/openapi.json breaks what the apps already use (e.g. a response field removed, a field made
# required in a request, an endpoint deleted). Uses oasdiff (https://github.com/oasdiff/oasdiff).
#   scripts/api-breaking-check.sh <base-spec.json> <new-spec.json> [allow]
# With "allow" (an approved breaking change), the changes are printed but do not fail.
set -uo pipefail
base="$1"; new="$2"; allow="${3:-}"
if [ ! -s "$base" ]; then echo "No earlier API description to compare with; nothing to check."; exit 0; fi
out=$(oasdiff breaking "$base" "$new" --fail-on ERR 2>&1); code=$?
echo "$out"
if [ $code -ne 0 ]; then
  if [ "$allow" = "allow" ]; then
    echo "::warning::Breaking API change approved for this change (label or commit marker). Update the web and mobile apps in step."
    exit 0
  fi
  echo "::error::Breaking API change. The apps in use would break. Keep the old field or endpoint (add new ones beside it), or get the change approved: PR label 'breaking-api-approved', or '[breaking-api]' in the commit message."
  exit 1
fi
