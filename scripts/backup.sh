#!/usr/bin/env bash
set -euo pipefail

# Encrypted PostgreSQL logical backup (run every 6 hours via cron/systemd timer).
# Policy: 30d daily retention, 12w weekly retention, 6h RPO.
# Required env:
#   DATABASE_URL or PGHOST/PGPORT/PGDATABASE/PGUSER/PGPASSWORD
#   BACKUP_AGE_RECIPIENT (age public key) OR BACKUP_GPG_PASSPHRASE_FILE
# Optional env:
#   BACKUP_DIR (default: ./backups)
#   BACKUP_UPLOAD_CMD (e.g., "rclone copyto %FILE% remote:bucket/splitit/%NAME%")

BACKUP_DIR="${BACKUP_DIR:-./backups}"
mkdir -p "$BACKUP_DIR"

STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
BASE_NAME="splitit-${STAMP}.dump.zst"
PLAIN_DUMP="${BACKUP_DIR}/${BASE_NAME}"

echo "Creating compressed PostgreSQL dump..."
pg_dump --format=custom --no-owner --no-acl "${DATABASE_URL:+--dbname=$DATABASE_URL}" \
  | zstd -T0 -q -o "$PLAIN_DUMP"

if [[ -n "${BACKUP_AGE_RECIPIENT:-}" ]]; then
  ENC_FILE="${PLAIN_DUMP}.age"
  age -r "$BACKUP_AGE_RECIPIENT" -o "$ENC_FILE" "$PLAIN_DUMP"
  rm -f "$PLAIN_DUMP"
elif [[ -n "${BACKUP_GPG_PASSPHRASE_FILE:-}" ]]; then
  ENC_FILE="${PLAIN_DUMP}.gpg"
  gpg --batch --yes --symmetric --cipher-algo AES256 \
    --passphrase-file "$BACKUP_GPG_PASSPHRASE_FILE" \
    --output "$ENC_FILE" "$PLAIN_DUMP"
  rm -f "$PLAIN_DUMP"
else
  echo "ERROR: Set BACKUP_AGE_RECIPIENT or BACKUP_GPG_PASSPHRASE_FILE for encrypted backups." >&2
  rm -f "$PLAIN_DUMP"
  exit 1
fi

sha256sum "$ENC_FILE" > "${ENC_FILE}.sha256"
echo "Encrypted backup ready: ${ENC_FILE}"

if [[ -n "${BACKUP_UPLOAD_CMD:-}" ]]; then
  FILE_NAME="$(basename "$ENC_FILE")"
  CMD="${BACKUP_UPLOAD_CMD//%FILE%/$ENC_FILE}"
  CMD="${CMD//%NAME%/$FILE_NAME}"
  echo "Uploading backup off-server..."
  eval "$CMD"
fi

# Prune local daily copies older than 30 days (keep off-server weekly archives for 12 weeks).
find "$BACKUP_DIR" -name 'splitit-*.dump.zst.*' -mtime +30 -delete
