#!/usr/bin/env bash
# Dumps the Maney database to /var/backups/maney (pg_dump custom format, already compressed).
# Usage: maney-backup.sh [nightly|pre-deploy|manual]
# Keeps 30 days of nightly dumps and the last 10 pre-deploy dumps. If ~/.config/maney/offsite-backup
# exists and is executable, it is called with the new file to copy it off this machine.
# Restore: docker exec -i maney-db-1 sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists --no-owner' < FILE
set -euo pipefail

main() {
    local kind=${1:-manual}
    local dir=${MANEY_BACKUP_DIR:-/var/backups/maney}
    local container=${MANEY_DB_CONTAINER:-maney-db-1}
    umask 077
    mkdir -p "$dir"

    local file
    file="$dir/maney-$(date +%Y%m%d-%H%M%S)-$kind.dump"
    # The variables are expanded inside the container, where the Postgres image defines them.
    # shellcheck disable=SC2016
    docker exec "$container" sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$file.part"
    mv "$file.part" "$file"
    echo "Backup written: $file ($(du -h "$file" | cut -f1))"

    find "$dir" -maxdepth 1 -name 'maney-*-nightly.dump' -mtime +30 -delete
    find "$dir" -maxdepth 1 -name 'maney-*-pre-deploy.dump' | sort -r | tail -n +11 | xargs -r rm --

    local offsite="$HOME/.config/maney/offsite-backup"
    if [[ -x $offsite ]]; then
        "$offsite" "$file"
    fi
}

# Everything runs from main, so bash has read the whole file before a git pull can change it.
main "$@"; exit
