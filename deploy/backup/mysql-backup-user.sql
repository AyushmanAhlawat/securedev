-- J4.5: the MySQL user for securedev-backup.sh: exactly what mysqldump --single-transaction --routines --triggers
-- --no-tablespaces needs on one database, nothing else (no writes, no other databases, no PROCESS/RELOAD).
-- Run once as an admin; replace the password (generate: openssl rand -base64 30).
CREATE USER 'securedev_backup'@'localhost' IDENTIFIED BY 'replace-with-a-generated-password';
GRANT SELECT, SHOW VIEW, TRIGGER ON `secureDev`.* TO 'securedev_backup'@'localhost';
-- --routines reads routine bodies from information_schema/mysql.proc equivalents:
GRANT SHOW_ROUTINE ON *.* TO 'securedev_backup'@'localhost';
