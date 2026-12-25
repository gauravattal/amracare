#!/bin/bash
# DEV-016 (CI job "infra"). Every vault_ variable the Ansible roles use must be written by new-secrets.sh
# and listed in vault.example.yml, or a freshly made production vault breaks the first deploy.
set -euo pipefail
cd "$(dirname "$0")/../.."
used=$(grep -rhoE 'vault_[a-z0-9_]+' infra/ansible/roles infra/ansible/inventories/production/group_vars/all/main.yml | sort -u)
written=$(sed -n '/<<YAML/,/^YAML$/p' scripts/infra/new-secrets.sh | grep -oE '^vault_[a-z0-9_]+' | sort -u)
listed=$(grep -oE '^vault_[a-z0-9_]+' infra/ansible/inventories/production/group_vars/all/vault.example.yml | sort -u)
bad=0
missing=$(comm -23 <(echo "$used") <(echo "$written"))
[ -z "$missing" ] || { echo "new-secrets.sh does not write:" $missing >&2; bad=1; }
missing=$(comm -23 <(echo "$used") <(echo "$listed"))
[ -z "$missing" ] || { echo "vault.example.yml does not list:" $missing >&2; bad=1; }
[ $bad = 0 ] && echo "secret list: ok"
exit $bad
