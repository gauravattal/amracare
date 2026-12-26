#!/bin/bash
# DEV-016. Makes infra/ansible/inventories/<env>/group_vars/all/vault.yml with strong random secrets.
# Usage: scripts/infra/new-secrets.sh [production]
# Then fill in the few values that come from outside (GitHub token, S3 keys, SMTP, WhatsApp) and encrypt:
#   ansible-vault encrypt infra/ansible/inventories/production/group_vars/all/vault.yml
set -euo pipefail
env=${1:-production}
dir=$(cd "$(dirname "$0")/../../infra/ansible/inventories/$env/group_vars/all" && pwd)
out=$dir/vault.yml
[ -e "$out" ] && { echo "$out already exists; not overwriting secrets" >&2; exit 1; }
rnd() { openssl rand -base64 48 | tr -d '/+=\n' | cut -c1-40; }
umask 077
cat > "$out" <<YAML
# AmraCare $env secrets. ENCRYPT BEFORE COMMITTING:  ansible-vault encrypt $out
vault_postgres_superuser_password: "$(rnd)"
vault_db_owner_password: "$(rnd)"
vault_db_app_password: "$(rnd)"
vault_db_keycloak_password: "$(rnd)"
vault_db_exporter_password: "$(rnd)"
vault_db_replication_password: "$(rnd)"   # DEV-062: db-2 (replica) copies db-1 with it
vault_rabbit_password: "$(rnd)"
vault_internal_secret: "$(rnd)"
vault_keycloak_backend_secret: "$(rnd)"   # DEV-020/021: the backend manages staff logins with it
vault_keycloak_admin_password: "$(rnd)"
vault_grafana_admin_password: "$(rnd)"
vault_pgbackrest_cipher_pass: "$(rnd)"
vault_restic_password: "$(rnd)"
vault_sms_webhook_secret: "$(rnd)"
# Fill these in from the services you signed up for:
vault_registry_password: ""            # GitHub classic token with read:packages (to pull images from ghcr.io)
vault_offsite_s3_access_key: ""
vault_offsite_s3_secret_key: ""
vault_smtp_password: ""
vault_wa_access_token: "not-set"
vault_wa_app_secret: "not-set"
vault_wa_verify_token: "$(rnd)"
vault_cashfree_app_id: "not-set"       # Cashfree live App ID (Developers > API Keys); never in chat or git
vault_cashfree_secret_key: "not-set"
YAML
echo "wrote $out"
echo "1. fill in the empty values   2. ansible-vault encrypt $out   3. keep the vault password AND a copy of"
echo "   vault_pgbackrest_cipher_pass / vault_restic_password somewhere safe off the servers (password manager)"
