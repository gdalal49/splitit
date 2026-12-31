#!/usr/bin/env bash
set -euo pipefail

# Monthly isolated restore verification drill.
# Usage:
#   RESTORE_DATABASE_URL=postgres://... BACKUP_FILE=./backups/splitit-....dump.zst.age ./scripts/restore-drill.sh
# Decrypts into a temporary file, restores into an ISOLATED database, checks Flyway & row counts, records elapsed time.

BACKUP_FILE="${BACKUP_FILE:?Set BACKUP_FILE}"
RESTORE_DATABASE_URL="${RESTORE_DATABASE_URL:?Set RESTORE_DATABASE_URL to an isolated drill database}"

START_TS="$(date +%s)"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

PLAIN_DUMP="${TMP_DIR}/restore.dump.zst"
if [[ "$BACKUP_FILE" == *.age ]]; then
  : "${BACKUP_AGE_IDENTITY:?Set BACKUP_AGE_IDENTITY (private key file)}"
  age -d -i "$BACKUP_AGE_IDENTITY" -o "$PLAIN_DUMP" "$BACKUP_FILE"
elif [[ "$BACKUP_FILE" == *.gpg ]]; then
  : "${BACKUP_GPG_PASSPHRASE_FILE:?Set BACKUP_GPG_PASSPHRASE_FILE}"
  gpg --batch --yes --decrypt --passphrase-file "$BACKUP_GPG_PASSPHRASE_FILE" \
    --output "$PLAIN_DUMP" "$BACKUP_FILE"
else
  echo "ERROR: Unsupported backup extension: $BACKUP_FILE" >&2
  exit 1
fi

if [[ -f "${BACKUP_FILE}.sha256" ]]; then
  (cd "$(dirname "$BACKUP_FILE")" && sha256sum -c "$(basename "${BACKUP_FILE}.sha256")")
fi

zstd -d -q "$PLAIN_DUMP" -o "${TMP_DIR}/restore.dump"
pg_restore --clean --if-exists --no-owner --no-acl --dbname="$RESTORE_DATABASE_URL" "${TMP_DIR}/restore.dump"

echo "Verifying restored schema and representative counts..."
psql "$RESTORE_DATABASE_URL" -v ON_ERROR_STOP=1 -c "
  select 'flyway_schema_history' as table_name, count(*) from flyway_schema_history
  union all select 'accounts', count(*) from accounts
  union all select 'groups', count(*) from groups
  union all select 'expenses', count(*) from expenses
  union all select 'settlements', count(*) from settlements;
"

ELAPSED="$(( $(date +%s) - START_TS ))"
echo "Restore drill completed successfully in ${ELAPSED}s."
