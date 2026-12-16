# DEV-016: PostgreSQL 18 with pgBackRest (encrypted backups and continuous WAL archiving) in the same image,
# because archive_command runs inside the database container.
FROM postgres:18.7-trixie
LABEL org.opencontainers.image.source="https://github.com/gauravattal/amracare" \
      org.opencontainers.image.description="AmraCare PostgreSQL 18 with pgBackRest"
# The official image already has the PostgreSQL apt repository, which carries pgBackRest.
RUN apt-get update \
 && apt-get install -y --no-install-recommends pgbackrest ca-certificates \
 && rm -rf /var/lib/apt/lists/* \
 && install -d -o postgres -g postgres -m 0750 /var/log/pgbackrest /var/spool/pgbackrest /var/lib/pgbackrest /etc/pgbackrest/conf.d \
 && pgbackrest version
ENV TZ=Asia/Kolkata
