#!/bin/bash
# DEV-016 (CI job "infra"). Fails if a vault.yml other than the test one is committed unencrypted.
set -euo pipefail
cd "$(dirname "$0")/../.."
bad=0
while IFS= read -r f; do
  [ "$f" = infra/ansible/inventories/test/group_vars/all/vault.yml ] && continue
  if [[ $(head -1 "$f") != '$ANSIBLE_VAULT;'* ]]; then echo "NOT ENCRYPTED: $f" >&2; bad=1; fi
done < <(git ls-files '*vault.yml')
[ $bad = 0 ] && echo "vault files: ok"
exit $bad
