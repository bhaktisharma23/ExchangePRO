#!/usr/bin/env sh
# Restores a backup made by backup-db.sh into a database (default: a NEW database, so nothing is overwritten).
#   scripts/restore-db.sh backups/exchangepro-20261130-101500.dump                 -> database exchangepro_restore
#   scripts/restore-db.sh backups/exchangepro-20261130-101500.dump exchangepro     -> REPLACES the live database
# Stop the backend before restoring over the live database.
set -eu
cd "$(dirname "$0")/.."
FILE="${1:?usage: restore-db.sh <dump file> [target database]}"
TARGET="${2:-exchangepro_restore}"
USER="${POSTGRES_USER:-exchangepro}"
docker compose exec -T postgres dropdb -U "$USER" --if-exists "$TARGET"
docker compose exec -T postgres createdb -U "$USER" "$TARGET"
docker compose exec -T postgres pg_restore -U "$USER" -d "$TARGET" --no-owner --exit-on-error < "$FILE"
echo "Restored $FILE into database $TARGET"
