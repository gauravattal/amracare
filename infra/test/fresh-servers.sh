#!/bin/bash
# DEV-016 test only. Usage: infra/test/fresh-servers.sh up|down
#        infra/test/fresh-servers.sh registry   (only the image registry; kept by "up", removed by "down")
# Starts, on this machine, what a fresh production setup looks like from the outside:
#   app-1 172.30.0.11, db-1 172.30.0.12 and db-2 172.30.0.13 (DEV-062) : "fresh VPS" containers (systemd, SSH, root key login)
#   registry 172.30.0.5:5000 (also localhost:5005) : where the test images are pushed
#   s3 172.30.0.6:8443 (HTTPS, self-signed) : SeaweedFS standing in for the off-site S3 storage
# Needs Docker and the wireguard kernel module (modprobe wireguard). The containers are privileged.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
net=amracare-test

servers_down() {
  docker rm -f app-1 db-1 db-2 amracare-test-s3 >/dev/null 2>&1 || true
  docker volume rm -f app-1-docker db-1-docker db-2-docker >/dev/null 2>&1 || true
}

down() {
  servers_down
  docker rm -f amracare-test-registry >/dev/null 2>&1 || true
  docker network rm "$net" >/dev/null 2>&1 || true
}

registry() {
  docker network inspect "$net" >/dev/null 2>&1 || docker network create --subnet 172.30.0.0/24 "$net" >/dev/null
  docker inspect amracare-test-registry >/dev/null 2>&1 || \
    docker run -d --name amracare-test-registry --network "$net" --ip 172.30.0.5 -p 127.0.0.1:5005:5000 \
      registry:3.1.4 >/dev/null
  echo "registry: localhost:5005 (servers see it as 172.30.0.5:5000)"
}

up() {
  servers_down
  registry
  mkdir -p "$here/.ssh" "$here/.s3"
  [ -f "$here/.ssh/id_ed25519" ] || ssh-keygen -q -t ed25519 -N "" -C amracare-test -f "$here/.ssh/id_ed25519"
  cp "$here/.ssh/id_ed25519.pub" "$here/vps/authorized_keys"
  docker build -q -t amracare-test-vps "$here/vps" >/dev/null

  # Off-site S3 stand-in, with TLS (pgBackRest only speaks HTTPS to S3).
  [ -f "$here/.s3/tls.crt" ] || openssl req -x509 -newkey rsa:2048 -nodes -days 7 -subj "/CN=172.30.0.6" \
      -addext "subjectAltName=IP:172.30.0.6" -keyout "$here/.s3/tls.key" -out "$here/.s3/tls.crt" 2>/dev/null
  chmod 0644 "$here/.s3/tls.key"
  cat > "$here/.s3/s3.json" <<'JSON'
{"identities":[{"name":"amracare","credentials":[{"accessKey":"testkey","secretKey":"testsecret"}],"actions":["Admin","Read","Write","List","Tagging"]}]}
JSON
  docker run -d --name amracare-test-s3 --network "$net" --ip 172.30.0.6 -v "$here/.s3:/certs:ro" \
    chrislusf/seaweedfs:4.58 server -dir=/data -s3 -s3.port=8443 -s3.config=/certs/s3.json \
    -s3.cert.file=/certs/tls.crt -s3.key.file=/certs/tls.key >/dev/null

  for h in app-1:11 db-1:12 db-2:13; do
    name=${h%%:*}; ip=172.30.0.${h##*:}
    extra=()
    [ "$name" != app-1 ] && extra=(-v /dev:/dev)     # the encrypted disk needs loop and device-mapper devices
    docker run -d --name "$name" --hostname "$name" --network "$net" --ip "$ip" \
      --privileged --cgroupns=private --security-opt seccomp=unconfined --security-opt apparmor=unconfined \
      --tmpfs /tmp --tmpfs /run --tmpfs /run/lock -v /lib/modules:/lib/modules:ro \
      -v "$name-docker":/var/lib/docker "${extra[@]}" amracare-test-vps >/dev/null
  done

  for ip in 172.30.0.11 172.30.0.12 172.30.0.13; do
    for _ in $(seq 1 60); do
      ssh -q -i "$here/.ssh/id_ed25519" -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o ConnectTimeout=2 \
        "root@$ip" true && break
      sleep 2
    done
  done
  for _ in $(seq 1 30); do
    docker exec amracare-test-s3 sh -c 'echo "s3.bucket.create -name amracare-backups" | weed shell -master=localhost:9333' \
      >/dev/null 2>&1 && break
    sleep 2
  done
  echo "fresh servers up: app-1 172.30.0.11, db-1 172.30.0.12, db-2 172.30.0.13 (root key: infra/test/.ssh/id_ed25519)"
}

"${1:-up}"
