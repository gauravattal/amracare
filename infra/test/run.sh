#!/bin/bash
# DEV-016 test only: proves a fresh server reaches a working AmraCare from the scripts alone.
# Steps: fresh servers → bootstrap.yml as root → site.yml → outside smoke test → firewall, WireGuard, encrypted disk,
# backups to both places, restore drill from both, monitoring targets → reboot db-1 (disk unlocks itself) →
# site.yml again must change nothing → DEV-062: db-2 streams from db-1; failover drill (db-1 lost, db-2 promoted, the app
# moved, the old primary fenced, then rebuilt as the new replica).
# Needs: images pushed to localhost:5005 (infra/scripts/build-images.sh localhost:5005 test amracare.test).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ansible_dir=$here/../ansible
inv=$ansible_dir/inventories/test/hosts.yml
key=$here/.ssh/id_ed25519
logs=$here/logs; mkdir -p "$logs"
# One reused SSH connection per server: the firewall rate-limits new SSH connections (ufw "limit": 6 in 30 s).
ssh_opts=(-q -i "$key" -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o ConnectTimeout=5
          -o ControlMaster=auto -o "ControlPath=/tmp/amracare-test-%r@%h" -o ControlPersist=600)
on() { local host=$1; shift; ssh "${ssh_opts[@]}" "amracare@$host" "sudo bash -c $(printf '%q' "$*")"; }
step() { echo; echo "=== $(date +%T) $*"; }
fail() { echo "FAILED: $*" >&2; exit 1; }
APP=172.30.0.11; DB=172.30.0.12; DB2=172.30.0.13
# psql as the database superuser on a database server: psql_on <ip> <sql>
psql_on() { local host=$1; shift; on "$host" "docker exec -u postgres amracare-postgres psql -X -At -v ON_ERROR_STOP=1 -d postgres -c $(printf '%q' "$*")"; }

step "1. Fresh servers"
"$here/fresh-servers.sh" up

cd "$ansible_dir"
export ANSIBLE_FORCE_COLOR=1
step "2. bootstrap.yml as root"
ansible-playbook -i "$inv" bootstrap.yml -e ansible_user=root | tee "$logs/bootstrap.log"

step "3. site.yml"
ansible-playbook -i "$inv" site.yml | tee "$logs/site-1.log"

step "4. Root can no longer log in"
if ssh -q -i "$key" -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o ConnectTimeout=5 "root@$APP" true; then
  fail "root login still works"; fi
echo ok

step "5. Smoke test from outside"
"$here/../scripts/smoke-test.sh" amracare.test "$APP" --insecure

step "6. Only the expected ports answer from outside"
port_open() { timeout 3 bash -c "exec 3<>/dev/tcp/$1/$2" 2>/dev/null; }
for p in 80 443; do port_open $APP $p || fail "app-1 port $p should be open"; done
for p in 3000 5432 5672 8080 8081 8180 9090 9093 9100 15672; do ! port_open $APP $p || fail "app-1 port $p should be closed"; done
# (port 22 is shown open by the SSH session itself; probing it would trip the rate limit)
for p in 5432 9100 9187; do ! port_open $DB $p || fail "db-1 port $p should be closed from outside"; done
for p in 5432 9100 9187; do ! port_open $DB2 $p || fail "db-2 port $p should be closed from outside"; done
echo ok

step "7. WireGuard: app-1 reaches PostgreSQL on db-1 only through the tunnel"
on $APP "wg show wg0 latest-handshakes | awk '{exit !(\$2 > 0)}'" || fail "no WireGuard handshake"
on $APP "nc -z -w 3 10.70.0.2 5432" || fail "app-1 cannot reach db-1:5432 over WireGuard"
echo ok

step "8. Encrypted database disk; the key is not on db-1"
on $DB "cryptsetup status amracare-pgdata | grep -q 'type:    LUKS2'" || fail "LUKS mapping not active"
on $DB "findmnt -n -o SOURCE /srv/pgdata | grep -q amracare-pgdata" || fail "/srv/pgdata not on the encrypted disk"
on $DB "docker inspect -f '{{range .Mounts}}{{.Source}} {{end}}' amracare-postgres | grep -q /srv/pgdata/db" || fail "postgres data not on /srv/pgdata/db"
keyval=$(on $APP "cat /etc/amracare/keys/db-1-data.key")
if on $DB "grep -rqsF '$keyval' /etc /srv/amracare /root /home /var/lib/amracare* /usr/local 2>/dev/null"; then fail "disk key found on db-1"; fi
echo ok

step "8b. db-2 (DEV-062): its own encrypted disk and key, a streaming replica of db-1, read-only; reports read from it"
on $DB2 "cryptsetup status amracare-pgdata-2 | grep -q 'type:    LUKS2'" || fail "db-2 LUKS mapping not active"
on $DB2 "findmnt -n -o SOURCE /srv/pgdata | grep -q amracare-pgdata-2" || fail "db-2 /srv/pgdata not on its encrypted disk"
key2=$(on $APP "cat /etc/amracare/keys/db-2-data.key")
[ -n "$key2" ] && [ "$key2" != "$keyval" ] || fail "db-2 has no disk key of its own"
if on $DB2 "grep -rqsF '$key2' /etc /srv/amracare /root /home /var/lib/amracare* /usr/local 2>/dev/null"; then fail "disk key found on db-2"; fi
[ "$(psql_on $DB "SELECT application_name || ' ' || state FROM pg_stat_replication")" = "db_2 streaming" ] || fail "db-2 is not streaming from db-1"
mark="copied-$(date +%s)"
psql_on $DB "CREATE TABLE IF NOT EXISTS drill (mark text, at timestamptz DEFAULT now()); INSERT INTO drill (mark) VALUES ('$mark')" >/dev/null
for _ in $(seq 1 30); do [ "$(psql_on $DB2 "SELECT count(*) FROM drill WHERE mark = '$mark'" 2>/dev/null)" = 1 ] && break; sleep 1; done
[ "$(psql_on $DB2 "SELECT count(*) FROM drill WHERE mark = '$mark'")" = 1 ] || fail "a change on db-1 did not reach db-2 within 30 seconds"
if psql_on $DB2 "INSERT INTO drill (mark) VALUES ('on the replica')" >/dev/null 2>&1; then fail "db-2 accepted a write"; fi
[ "$(psql_on $DB2 "SELECT count(*) FROM pg_database WHERE datname IN ('amracare', 'keycloak')")" = 2 ] || fail "db-2 lacks the databases"
on $APP "docker logs amracare-backend 2>&1 | grep -q 'reports read from the replica at jdbc:postgresql://10.70.0.3:5432/amracare'" \
  || fail "the backend does not read reports from db-2"
grep -q "this server is a replica" <<<"$(on $DB2 "/usr/local/sbin/amracare-db-backup diff")" || fail "db-2 should leave backups to the primary"
out=$(on $DB2 "/usr/local/sbin/amracare-promote" 2>&1 || true)
[[ $out == *"still answers"* ]] || fail "amracare-promote must refuse while db-1 answers: $out"
echo ok

step "9. Backups: database (both repositories) and files"
on $DB "/usr/local/sbin/amracare-db-backup diff"
on $DB "docker exec -u postgres amracare-postgres pgbackrest --stanza=amracare --output=json info" > "$logs/pgbackrest-info.json"
jq -e '[.[0].backup[].database["repo-key"]] | (index(1) != null) and (index(2) != null)' "$logs/pgbackrest-info.json" >/dev/null \
  || fail "backups missing from a repository"
on $APP "/usr/local/sbin/amracare-file-backup"
on $APP "set -a; . /etc/amracare/restic.env; restic --insecure-tls snapshots --json" | jq -e 'length >= 1' >/dev/null || fail "no restic snapshot"
echo ok

step "10. Restore drill from the local copy and from off-site"
on $DB "/usr/local/sbin/amracare-restore-drill 1" | tee "$logs/drill-1.log"
on $DB "/usr/local/sbin/amracare-restore-drill 2" | tee "$logs/drill-2.log"
grep -q "amracare migrations applied: [1-9]" "$logs/drill-1.log" || fail "restored database has no AmraCare tables"

step "11. Monitoring sees every target"
for _ in $(seq 1 30); do
  down=$(on $APP "curl -s 127.0.0.1:9090/api/v1/targets" | jq -r '[.data.activeTargets[] | select(.health != "up") | .labels.job] | join(",")')
  [ -z "$down" ] && break
  sleep 10
done
[ -z "$down" ] || fail "Prometheus targets not up: $down"
echo ok

step "12. Reboot db-1: the disk unlocks itself with the key from app-1, the app reconnects"
ssh -O exit "${ssh_opts[@]}" "amracare@$DB" 2>/dev/null || true
docker restart db-1 >/dev/null
sleep 15
for _ in $(seq 1 60); do on $DB "docker inspect -f '{{.State.Health.Status}}' amracare-postgres 2>/dev/null | grep -q healthy" && break; sleep 5; done
on $DB "systemctl is-active amracare-unlock" || fail "unlock service not active after reboot"
for _ in $(seq 1 60); do [ "$(psql_on $DB2 "SELECT status FROM pg_stat_wal_receiver" 2>/dev/null)" = streaming ] && break; sleep 5; done
[ "$(psql_on $DB2 "SELECT status FROM pg_stat_wal_receiver")" = streaming ] || fail "db-2 did not resume copying after db-1 rebooted"
for _ in $(seq 1 30); do
  health=$(on $APP "docker exec amracare-backend bash -c 'exec 3<>/dev/tcp/127.0.0.1/8081; printf \"GET /actuator/health HTTP/1.0\r\n\r\n\" >&3; cat <&3'" || true)
  [[ $health == *'"status":"UP"'* ]] && break
  sleep 5
done
# Keycloak reconnects to its database by itself; give it up to two minutes.
for _ in $(seq 1 24); do
  page=$(curl -sk --max-time 10 --resolve login.amracare.test:443:$APP \
    "https://login.amracare.test/realms/amracare/protocol/openid-connect/auth?client_id=amracare-web&response_type=code&scope=openid&redirect_uri=https://app.amracare.test/callback&code_challenge=x0123456789012345678901234567890123456789ab&code_challenge_method=S256" || true)
  [[ $page == *"<form"* ]] && break
  sleep 5
done
"$here/../scripts/smoke-test.sh" amracare.test "$APP" --insecure

step "13. A second run changes nothing"
ansible-playbook -i "$inv" site.yml | tee "$logs/site-2.log"
sed 's/\x1b\[[0-9;]*m//g' "$logs/site-2.log" | grep -E '^(app-1|db-1|db-2) +:' | tee "$logs/recap-2.txt"
if grep -qEv 'changed=0 ' "$logs/recap-2.txt"; then
  sed 's/\x1b\[[0-9;]*m//g' "$logs/site-2.log" | grep -B3 '^changed:' | head -60
  fail "second run changed something"
fi

step "14. Failover drill (DEV-062): db-1 is lost; db-2 promoted and the app moved within 30 minutes, at most 5 minutes of data lost"
mark="before-failover-$(date +%s)"
psql_on $DB "INSERT INTO drill (mark) VALUES ('$mark')" >/dev/null
lost_at=$(date +%s)
# The whole server is gone: PostgreSQL killed (no clean shutdown), the disk closed, the machine off.
on $DB "docker kill amracare-postgres >/dev/null; systemctl stop docker docker.socket; umount /srv/pgdata; cryptsetup close amracare-pgdata"
ssh -O exit "${ssh_opts[@]}" "amracare@$DB" 2>/dev/null || true
docker stop db-1 >/dev/null
on $DB2 "/usr/local/sbin/amracare-promote" | tee "$logs/promote.log"
on $APP "/usr/local/sbin/amracare-use-db db-2" | tee "$logs/use-db.log"
for _ in $(seq 1 24); do
  page=$(curl -sk --max-time 10 --resolve login.amracare.test:443:$APP \
    "https://login.amracare.test/realms/amracare/protocol/openid-connect/auth?client_id=amracare-web&response_type=code&scope=openid&redirect_uri=https://app.amracare.test/callback&code_challenge=x0123456789012345678901234567890123456789ab&code_challenge_method=S256" || true)
  [[ $page == *"<form"* ]] && break
  sleep 5
done
"$here/../scripts/smoke-test.sh" amracare.test "$APP" --insecure
took=$(( $(date +%s) - lost_at ))
[ "$(psql_on $DB2 "SELECT count(*) FROM drill WHERE mark = '$mark'")" = 1 ] || fail "the last change before the failover was lost"
psql_on $DB2 "INSERT INTO drill (mark) VALUES ('after-failover')" >/dev/null || fail "db-2 does not take writes after promotion"
echo "failover drill: service back on db-2 in $took seconds (target 1800); the last change before the loss is there" | tee "$logs/failover.txt"
[ "$took" -le 1800 ] || fail "failover took $took seconds, over 30 minutes"
for _ in $(seq 1 60); do
  on $DB2 "docker exec -u postgres amracare-postgres pgbackrest --stanza=amracare --output=json info" > "$logs/pgbackrest-info-db2.json" 2>/dev/null || true
  jq -e '[.[0].backup[] | select(.database["repo-key"] == 1)] | length >= 1' "$logs/pgbackrest-info-db2.json" >/dev/null 2>&1 && break
  sleep 5
done
jq -e '[.[0].backup[] | select(.database["repo-key"] == 1)] | length >= 1' "$logs/pgbackrest-info-db2.json" >/dev/null || fail "db-2 made no backup of its own"

step "15. The old primary comes back: it is fenced (no disk key, no database), so there is never a second primary"
docker start db-1 >/dev/null
sleep 40
on $APP "test -f /etc/amracare/keys/db-1.fenced" || fail "db-1 not fenced"
if on $APP "nc -z -w 3 10.70.0.2 5432"; then fail "the old primary's database came back"; fi
on $DB "test ! -e /dev/mapper/amracare-pgdata" || fail "the old primary's disk was unlocked"
echo ok

step "16. Rebuild db-1 as the replica of db-2 (runbook section 11), with db_host: db-2"
on $DB "systemctl stop amracare-unlock docker docker.socket || true; rm -f /srv/luks/pgdata.img"
on $APP "rm -f /etc/amracare/keys/db-1.fenced"
ansible-playbook -i "$inv" site.yml -e db_host=db-2 | tee "$logs/site-3.log"
[ "$(psql_on $DB2 "SELECT application_name || ' ' || state FROM pg_stat_replication")" = "db_1 streaming" ] || fail "db-1 is not streaming from db-2"
[ "$(psql_on $DB "SELECT count(*) FROM drill WHERE mark = 'after-failover'")" = 1 ] || fail "db-1 lacks the changes made on db-2"
on $APP "grep -q '^AMRACARE_DB_URL=jdbc:postgresql://10.70.0.3:' /etc/amracare/env/backend.env" || fail "the app is not on db-2"
on $APP "grep -q '^AMRACARE_REPORTS_DB_URL=jdbc:postgresql://10.70.0.2:' /etc/amracare/env/backend.env" || fail "reports do not read db-1, the new replica"
"$here/../scripts/smoke-test.sh" amracare.test "$APP" --insecure

step "ALL CHECKS PASSED"
