# DEV-016 test only: a container that behaves like a brand-new Hostinger VPS with Ubuntu 24.04
# (systemd, OpenSSH, Python, root login with an SSH key). infra/test/fresh-servers.sh starts two of them.
FROM ubuntu:24.04
ENV container=docker DEBIAN_FRONTEND=noninteractive
RUN apt-get update \
 && apt-get install -y --no-install-recommends systemd systemd-sysv dbus openssh-server python3 sudo iproute2 \
      iptables kmod ca-certificates curl gnupg cron netcat-openbsd \
 && rm -rf /var/lib/apt/lists/* \
 && systemctl enable ssh \
 && systemctl mask systemd-udevd.service systemd-udevd-kernel.socket systemd-udevd-control.socket getty@tty1.service \
      systemd-logind.service sys-kernel-config.mount sys-kernel-debug.mount 2>/dev/null || true \
 && install -d -m 0700 /root/.ssh
COPY authorized_keys /root/.ssh/authorized_keys
RUN chmod 0600 /root/.ssh/authorized_keys
STOPSIGNAL SIGRTMIN+3
CMD ["/sbin/init"]
