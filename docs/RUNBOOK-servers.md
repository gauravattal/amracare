# AmraCare servers: runbook

How to bring up, run and recover the production servers. Everything is done by the scripts in `infra/ansible`;
you never install software on the servers by hand. Technical details are in `docs/DEVELOPMENT.md` section 11a.

```
             internet (only 80 and 443)
                     │
   app.amracare.in ──┤  app-1  Traefik (HTTPS) → web app, backend (/api), Keycloak (login.…)
   api.amracare.in ──┤         RabbitMQ, Gotenberg, Prometheus, Alertmanager, Grafana, restic
 login.amracare.in ──┘         holds the key for db-1's encrypted disk
                         │
                    WireGuard tunnel (10.70.0.1 ⇄ 10.70.0.2)
                         │
                       db-1  PostgreSQL 18 on an encrypted disk, pgBackRest
                             backups: on db-1 + off-site S3 (both encrypted)
```

## 1. What to buy and set up first (one time)

| What | Where | Notes |
|---|---|---|
| 2 × KVM 4 VPS | Hostinger hPanel → VPS | Location **India (Mumbai)**, OS **Ubuntu 24.04** (plain, not a Docker or panel template). In "SSH keys" add the public key of your laptop. Name them `app-1` and `db-1`. |
| Domain | your registrar | Three DNS **A records** pointing at **app-1's** public IP: `app`, `api`, `login` (e.g. `app.amracare.in`). Wait until `ping app.amracare.in` shows app-1's IP. |
| Off-site backup storage | a second, India-hosted provider with S3-compatible storage | One bucket (e.g. `amracare-backups`), an access key and secret with access to that bucket only. Note the endpoint address. |
| E-mail for alerts | any SMTP service (e.g. your Google Workspace or Zoho Mail) | Host and port, user name, password (app password), sender address. |
| GitHub token for images | github.com → Settings → Developer settings → Tokens (classic) | Scope **read:packages** only. The servers use it to download AmraCare's images. |
| Password manager | e.g. Bitwarden | For the vault password, the backup passwords and db-1's disk key (step 5). |

## 2. Your laptop (one time)

Mac or Linux (on Windows use WSL with Ubuntu):

```bash
git clone https://github.com/gauravattal/amracare && cd amracare
python3 -m venv ~/.venvs/amracare && . ~/.venvs/amracare/bin/activate
pip install -r infra/ansible/requirements.txt
```

## 3. Settings and secrets (one time)

1. `infra/ansible/inventories/production/hosts.yml`: put app-1's and db-1's public IPs.
2. `infra/ansible/inventories/production/group_vars/all/main.yml`: domain, `acme_email`, your SSH public key in
   `admin_ssh_keys`, the off-site storage (`offsite_s3_*`), alert e-mail (`alert_email_to`, `smtp_*`), WhatsApp number id.
3. Secrets:
   ```bash
   scripts/infra/new-secrets.sh            # writes vault.yml with strong random passwords
   # open infra/ansible/inventories/production/group_vars/all/vault.yml and fill the empty values
   ansible-vault encrypt infra/ansible/inventories/production/group_vars/all/vault.yml
   ```
   Choose a long vault password and save it in the password manager. Also save `vault_pgbackrest_cipher_pass` and
   `vault_restic_password` there: **without them no backup can ever be read**.
4. Commit and push the settings (the vault file is encrypted; CI refuses an unencrypted one).

## 4. First run on brand-new servers

```bash
cd infra/ansible
ansible-playbook bootstrap.yml -e ansible_user=root --ask-vault-pass   # as root: creates your admin user
ansible-playbook site.yml --ask-vault-pass                              # as admin: everything else (15–30 min)
../scripts/smoke-test.sh amracare.in                                    # checks it from outside
```

After `site.yml` root cannot log in any more; you log in with `ssh amracare@<ip>`.
If anything fails, fix the cause and run the same command again: every step is safe to repeat.

## 5. Right after the first run

1. **Save db-1's disk key** in the password manager:
   `ssh amracare@<app-1> sudo cat /etc/amracare/keys/db-1-data.key`.
   It lives only on app-1; if app-1 is lost you need it to open db-1's disk (section 9).
2. **Make the real Keycloak admin.** Open a tunnel and the admin console:
   `ssh -L 8180:127.0.0.1:8180 amracare@<app-1>` then http://localhost:8180/admin.
   Log in as `bootstrap-admin` with `vault_keycloak_admin_password`. In the master realm create your own admin
   user with a strong password and an authenticator app (OTP), log in as that user, then delete `bootstrap-admin`.
3. **Outside uptime check:** on a free monitoring service add HTTPS checks for `https://app.amracare.in/`
   (expects 200) and `https://api.amracare.in/api/me` (expects 401). These keep working when app-1 itself is down,
   which the monitoring on app-1 cannot.

## 6. Day to day

| Task | How |
|---|---|
| Release a new version | CI builds images for every commit on main (workflow "Images"). `ansible-playbook site.yml --tags deploy -e image_tag=<commit id> --ask-vault-pass` |
| Change a setting or secret | edit `main.yml` or `ansible-vault edit …/vault.yml`, then `ansible-playbook site.yml --ask-vault-pass` |
| Grafana, Prometheus, alerts | `ssh -L 3000:127.0.0.1:3000 -L 9090:127.0.0.1:9090 -L 9093:127.0.0.1:9093 amracare@<app-1>`, then http://localhost:3000 (user `admin`, `vault_grafana_admin_password`) |
| RabbitMQ screen | `ssh -L 15672:127.0.0.1:15672 amracare@<app-1>` → http://localhost:15672 (user `amracare`) |
| Logs of a service | `ssh amracare@<app-1> sudo docker logs --since 1h amracare-backend` (or `-keycloak`, `-traefik`…) |
| Security updates | install themselves every night. Reboot when `/var/run/reboot-required` exists: app-1 first, then db-1 (section 8) |

## 7. Backups

| What | When | Where | Kept |
|---|---|---|---|
| Database, full | Sunday 01:30 | db-1 (`/srv/pgbackrest`) and off-site | 2 full sets on db-1; 35 days off-site |
| Database, differential | Monday–Saturday 01:30 | same | same |
| Database changes (WAL) | continuously, at least every minute | same | with the backups |
| Files (settings, realm, Grafana, certificates) | daily 02:30 | off-site (restic) | 35 daily, 12 monthly |

All of it is encrypted before it leaves PostgreSQL or the server. Prometheus alerts if a backup is older than
36 hours or if WAL archiving fails.

Check: `ssh amracare@<db-1> sudo docker exec -u postgres amracare-postgres pgbackrest info`

**Restore drill, every month** (also required by the QA plan, QA-095):
```bash
ssh amracare@<db-1> sudo amracare-restore-drill 1   # from the copy on db-1
ssh amracare@<db-1> sudo amracare-restore-drill 2   # from off-site
```
It restores the latest backup into a throw-away database, checks the AmraCare tables are there, deletes it, and
prints how long it took. The live database is not touched.

## 8. Reboots

- **app-1**: `sudo reboot`. Everything starts by itself in about 2 minutes.
- **db-1**: reboot only while app-1 is up. At boot db-1 fetches its disk key from app-1 over WireGuard, unlocks the
  disk, then starts PostgreSQL. If app-1 is down it keeps trying for 10 minutes and then leaves the database off
  (on purpose: the database never starts on an unencrypted disk). Once app-1 is back:
  `sudo systemctl start amracare-unlock docker`.

## 9. When a server is lost

**db-1 lost, with db-2 running** (DEV-062; target: back within 30 minutes, at most 5 minutes of data lost): section 11.

**db-1 lost, without db-2** (target: back within 4 hours, at most about a minute of data lost):
1. New KVM 4 in Mumbai with Ubuntu 24.04; put its IP in `hosts.yml`.
2. `ansible-playbook bootstrap.yml -e ansible_user=root --ask-vault-pass --limit db-1`, then
   `ansible-playbook site.yml --ask-vault-pass`. db-1 comes up with a new, empty encrypted database.
3. Restore the off-site backup into it (stop the app first so nothing writes):
   ```bash
   ssh amracare@<app-1> 'cd /srv/amracare/app && sudo docker compose stop backend keycloak'
   ssh amracare@<db-1>
   sudo docker stop amracare-postgres
   sudo rm -rf /srv/pgdata/db/18
   sudo docker run --rm -u postgres -v /srv/amracare/db/pgbackrest.conf:/etc/pgbackrest/pgbackrest.conf:ro \
     -v /srv/pgbackrest:/var/lib/pgbackrest -v /srv/pgdata/db:/var/lib/postgresql \
     <image_registry>/amracare-postgres:<image_tag> \
     pgbackrest --stanza=amracare --repo=2 restore
   sudo docker start amracare-postgres          # replays the archived changes, then opens
   exit
   ssh amracare@<app-1> 'cd /srv/amracare/app && sudo docker compose start keycloak backend'
   ```
4. Run `site.yml` once more and the smoke test.

**app-1 lost** (about 1 hour):
1. New KVM 4; put its IP in `hosts.yml`; point the three DNS records at it.
2. **Before** `site.yml`, put back db-1's disk key, or db-1 cannot unlock at its next reboot:
   after `bootstrap.yml`, `ssh amracare@<new app-1>`, `sudo install -d -m 0711 /etc/amracare/keys` and write the
   key from the password manager to `/etc/amracare/keys/db-1-data.key`.
3. `ansible-playbook site.yml --ask-vault-pass`, then the smoke test.

With db-2, app-1 also holds db-2's key (`/etc/amracare/keys/db-2-data.key`); save it in the password manager as
well and put both back on a new app-1.

**Both lost, or the whole Mumbai location down**: new servers (another provider if needed), steps for db-1 then
app-1, restoring from off-site storage. Without the disk key, db-1's old disk is unreadable, but the off-site backups
are enough to rebuild everything (they need `vault_pgbackrest_cipher_pass`).

## 10. What is tested automatically

Every change to these scripts runs the workflow "Fresh server test" on GitHub: two brand-new Ubuntu 24.04
stand-in servers go through `bootstrap.yml` and `site.yml`, then it checks from outside (HTTPS, headers, blocked
admin and internal addresses), the firewall (only 22, 80, 443 open), WireGuard, the encrypted disk (and that its
key is not on db-1), backups to both places, restore drills from both, monitoring, a db-1 reboot, and that a second
run changes nothing. Since DEV-062 it adds db-2: its own encrypted disk and key, streaming from db-1, read-only,
reports reading from it, and the failover drill of section 11 (db-1 killed, db-2 promoted, the app moved, the time
checked against 30 minutes, the last change before the loss still there, the old db-1 fenced when it returns, then
rebuilt as the replica of db-2). It cannot test the parts only real servers have: Let's Encrypt certificates (needs the real
domain), Hostinger's network, and e-mail delivery.

## 11. The database replica (db-2) and failover

DEV-062. db-2 is a live copy of db-1: every change on db-1 reaches db-2 within seconds (PostgreSQL streaming
replication over WireGuard). Heavy reports (the owner dashboard) read from db-2, so they never slow the desk. If db-1
is lost, db-2 takes over in minutes instead of a 4-hour restore. Until db-2 is bought, everything works without it.

**Adding db-2** (a third KVM in Mumbai, same size as db-1):
1. Add the replication password to the vault (once): `ansible-vault edit inventories/production/group_vars/all/vault.yml`
   and add `vault_db_replication_password: "<40 random characters>"` (make it with `openssl rand -base64 30`).
2. Un-comment `db-2` in `inventories/production/hosts.yml` and put in its IP.
3. `ansible-playbook bootstrap.yml -e ansible_user=root --ask-vault-pass --limit db-2`, then
   `ansible-playbook site.yml --ask-vault-pass`. db-1 restarts PostgreSQL once (a few seconds) for the new replication
   settings: do it outside OPD hours. db-2 gets its own encrypted disk, copies db-1 (minutes for a small database),
   then follows it. The app starts reading reports from db-2.
4. Save db-2's disk key in the password manager: `ssh amracare@<app-1> sudo cat /etc/amracare/keys/db-2-data.key`.
5. Check: `ssh amracare@<db-1> sudo docker exec -u postgres amracare-postgres psql -c 'SELECT application_name, state FROM pg_stat_replication'`
   shows `db_2 | streaming`. Grafana and the alert **ReplicaBehind** watch it from then on.

**db-1 lost: fail over to db-2** (target 30 minutes; write down the start time):
1. Make sure db-1 is really gone or off (hPanel: stop the server). Two primaries would split the data.
2. `ssh amracare@<db-2> sudo amracare-promote`. It refuses while db-1 still answers; once you are sure db-1 is off,
   `sudo amracare-promote --force`. It prints when the last change was copied, promotes db-2 and starts its backups.
3. `ssh amracare@<app-1> sudo amracare-use-db db-2`. It points the app and Keycloak at db-2, restarts them, waits until
   the app is healthy, and **fences** db-1: app-1 stops giving db-1 its disk key, so if db-1 comes back it stays locked
   and can never be a second primary.
4. `../scripts/smoke-test.sh amracare.in`, then open the app and check today's bills are there.
5. In `inventories/production/group_vars/all/main.yml` set `db_host: db-2` and commit it. (Without this the next
   `site.yml` stops: it refuses to treat db-1's old database as a replica.)

**Make the old primary a replica** (when db-1 is back, or a new db-1 is bought): its old database is out of date and is
thrown away; it copies db-2 again.
1. New server: steps 1–2 of "db-1 lost, without db-2" (section 9), then go to step 4 here. The same server back:
   `ssh amracare@<db-1> 'sudo systemctl stop amracare-unlock docker docker.socket; sudo rm -f /srv/luks/pgdata.img'`.
2. `ssh amracare@<app-1> sudo rm /etc/amracare/keys/db-1.fenced` (lifts the fence).
3. With `db_host: db-2` in `main.yml`: `ansible-playbook site.yml --ask-vault-pass`. db-1 gets a fresh encrypted disk,
   copies db-2 and follows it; reports read from db-1.
4. db-2 is now the primary and stays so; there is no need to swap back. If you ever want to, repeat this section with
   the names swapped, outside hours.

**db-2 lost** (the replica): nothing stops; reports read from db-1 by themselves. Buy a new server and follow
"Adding db-2" from step 2. db-1 keeps changes for a stopped db-2 up to 16 GB, then lets it go to save its own
disk; a db-2 that was off that long must copy afresh: on db-2
`sudo systemctl stop amracare-unlock docker docker.socket; sudo rm -f /srv/luks/pgdata.img`, then `site.yml`.

**Failover drill, every quarter** (QA plan; done-when of DEV-062: "Failover drill meets 30-minute target"): on the
real servers, outside hours, do "db-1 lost: fail over to db-2" for real with db-1 stopped from hPanel, time it from
stopping db-1 to the smoke test passing, then "Make the old primary a replica". Write the time and the last-copied
time in the drill log. The Fresh server test does the same drill on every change to these scripts.

