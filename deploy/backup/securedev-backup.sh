#!/usr/bin/env bash
# J4.5: SecureDev's nightly backup. One run writes, into BACKUP_DIR:
#   securedev-<UTC time>.sql.gz.age    mysqldump --single-transaction of the database, gzipped, encrypted with age
#   securedev-<UTC time>.data.tar.gz.age  git mirrors + workspace git stores (+ work trees with INCLUDE_WORKSPACES=1)
#   securedev-<UTC time>.sha256        checksums of both files
# Encrypted to AGE_RECIPIENTS_FILE (public keys only: this server cannot read its own backups). Retention: daily
# files RETENTION_DAYS (14), the first backup of each month MONTHLY_RETENTION_DAYS (400). Copy BACKUP_DIR off the
# server (rclone/rsync, see docs/deploy-checklist.md). Configuration: /etc/securedev/backup.env (backup.env.example).
set -euo pipefail
umask 077

CONFIG_FILE="${SECUREDEV_BACKUP_CONFIG:-/etc/securedev/backup.env}"
# shellcheck source=/dev/null
[ -f "$CONFIG_FILE" ] && . "$CONFIG_FILE"

: "${BACKUP_DIR:?set BACKUP_DIR}"
: "${MYSQL_DEFAULTS_FILE:?set MYSQL_DEFAULTS_FILE (the backup user, not the app or read-only user)}"
: "${MYSQL_DATABASE:=secureDev}"
: "${DATA_ROOT:?set DATA_ROOT (the folder that holds data/)}"
: "${AGE_RECIPIENTS_FILE:?set AGE_RECIPIENTS_FILE (age public keys)}"
: "${RETENTION_DAYS:=14}"
: "${MONTHLY_RETENTION_DAYS:=400}"
: "${INCLUDE_WORKSPACES:=0}"

fail() { echo "securedev-backup: $*" >&2; exit 1; }
[ -s "$AGE_RECIPIENTS_FILE" ] || fail "no age recipients"
[ -d "$DATA_ROOT/data" ] || fail "no data folder in DATA_ROOT"
mkdir -p "$BACKUP_DIR"

stamp="$(date -u +%Y%m%d-%H%M%S)"
base="$BACKUP_DIR/securedev-$stamp"
trap 'rm -f "$base".*.partial' EXIT

# Database: one consistent snapshot without locking InnoDB tables; never the password on the command line.
mysqldump --defaults-extra-file="$MYSQL_DEFAULTS_FILE" --single-transaction --quick --no-tablespaces \
    --routines --triggers --set-gtid-purged=OFF --default-character-set=utf8mb4 "$MYSQL_DATABASE" \
  | gzip -6 | age -R "$AGE_RECIPIENTS_FILE" -o "$base.sql.gz.age.partial"

# Folders: git data of every company (service data and caches are rebuildable dev data: not included).
(
  cd "$DATA_ROOT"
  set -- data/*/git-mirrors data/*/git-workspace-stores
  if [ "$INCLUDE_WORKSPACES" = "1" ]; then set -- "$@" data/*/workspaces; fi
  existing=()
  for folder in "$@"; do if [ -d "$folder" ]; then existing+=("$folder"); fi; done
  if [ "${#existing[@]}" -eq 0 ]; then tar -cf - -T /dev/null; else tar -cf - "${existing[@]}"; fi
) | gzip -6 | age -R "$AGE_RECIPIENTS_FILE" -o "$base.data.tar.gz.age.partial"

mv "$base.sql.gz.age.partial" "$base.sql.gz.age"
mv "$base.data.tar.gz.age.partial" "$base.data.tar.gz.age"
( cd "$BACKUP_DIR" && shasum -a 256 "securedev-$stamp.sql.gz.age" "securedev-$stamp.data.tar.gz.age" ) > "$base.sha256"

# Retention: day-01 backups are the monthly ones.
for file in "$BACKUP_DIR"/securedev-*; do
  [ -f "$file" ] || continue
  name="${file##*/}"
  day="${name:16:2}"
  if [ "$day" = "01" ]; then keep_days="$MONTHLY_RETENTION_DAYS"; else keep_days="$RETENTION_DAYS"; fi
  if [ -n "$(find "$file" -mtime +"$keep_days" -print)" ]; then rm -f "$file"; fi
done

echo "securedev-backup: wrote securedev-$stamp ($(du -ch "$base".*.age | tail -1 | cut -f1))"
