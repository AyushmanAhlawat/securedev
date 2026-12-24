#!/usr/bin/env bash
# J4.5: restores one SecureDev backup (securedev-backup.sh) on a machine that holds the age PRIVATE key.
#   securedev-restore.sh <backup dir> <stamp, e.g. 20261224-031500> <age identity file> <mysql defaults file> \
#                        <target database> <target data root>
# The target database must exist and be empty; the target data root must not contain data/ yet. The backend must be
# stopped (production) or pointed at the restored copy (drill). Checks the checksums first.
set -euo pipefail
umask 077

[ "$#" -eq 6 ] || { echo "usage: $0 <backup dir> <stamp> <age identity> <mysql defaults file> <database> <data root>" >&2; exit 2; }
backup_dir="$1"; stamp="$2"; identity="$3"; defaults_file="$4"; database="$5"; data_root="$6"
base="securedev-$stamp"

fail() { echo "securedev-restore: $*" >&2; exit 1; }
[[ "$stamp" =~ ^[0-9]{8}-[0-9]{6}$ ]] || fail "invalid stamp"
[[ "$database" =~ ^[A-Za-z0-9_]{1,64}$ ]] || fail "invalid database name"
( cd "$backup_dir" && shasum -a 256 -c "$base.sha256" >/dev/null ) || fail "checksum mismatch"
[ ! -e "$data_root/data" ] || fail "the target data root already has data/"

tables="$(mysql --defaults-extra-file="$defaults_file" -N -e \
  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = '$database'")"
[ "$tables" = "0" ] || fail "the target database is not empty"

age -d -i "$identity" "$backup_dir/$base.sql.gz.age" | gunzip | mysql --defaults-extra-file="$defaults_file" "$database"
mkdir -p "$data_root"
age -d -i "$identity" "$backup_dir/$base.data.tar.gz.age" | gunzip | tar -xf - -C "$data_root"

echo "securedev-restore: restored $base into database $database and $data_root/data"
