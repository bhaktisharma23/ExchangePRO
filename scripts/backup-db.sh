#!/usr/bin/env sh
# Backs up the EXCHANGE PRO database from the Docker Compose "postgres" service.
#   scripts/backup-db.sh                 -> backups/exchangepro-YYYYMMDD-HHMMSS.dump
#   scripts/backup-db.sh my-file.dump
# Format: pg_dump custom format (compressed, restorable selectively with pg_restore).
# The dump is consistent: pg_dump reads one snapshot, so concurrent trading does not tear it.
set -eu
cd "$(dirname "$0")/.."
DB="${POSTGRES_DB:-exchangepro}"
USER="${POSTGRES_USER:-exchangepro}"
mkdir -p backups
OUT="${1:-backups/exchangepro-$(date +%Y%m%d-%H%M%S).dump}"
docker compose exec -T postgres pg_dump -U "$USER" -d "$DB" --format=custom --no-owner > "$OUT"
# A dump that pg_restore cannot list is not a backup.
docker compose exec -T postgres pg_restore --list < "$OUT" > /dev/null
echo "Backup written: $OUT ($(wc -c < "$OUT") bytes)"
