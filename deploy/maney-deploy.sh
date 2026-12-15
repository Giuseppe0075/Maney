#!/usr/bin/env bash
# Pull-based deploy, run every 5 minutes by maney-deploy.timer (see setup-server.sh).
# When origin/main has a new commit and the "CI" workflow passed on it: back up the database,
# fast-forward the checkout, rebuild and restart, then wait for the app's health check.
# GitHub never connects to this machine, so it needs no secrets and no inbound access.
# It only updates a Maney that is already running: the first start is done by hand (deploy/README.md).
set -euo pipefail

main() {
    local repo_dir app_container=maney-app-1 state_dir
    repo_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
    state_dir=${XDG_STATE_HOME:-$HOME/.local/state}/maney-deploy
    mkdir -p "$state_dir"
    cd "$repo_dir"

    if ! docker container inspect "$app_container" > /dev/null 2>&1; then
        echo "Maney has not been started here yet: start it once by hand (deploy/README.md)."
        return 0
    fi

    git fetch --quiet origin main
    local head target short
    head=$(git rev-parse HEAD)
    target=$(git rev-parse origin/main)
    [[ $head == "$target" ]] && return 0
    short=${target:0:7}

    if ! git merge-base --is-ancestor HEAD origin/main; then
        echo "error: this checkout has commits that are not on origin/main; fix it by hand." >&2
        return 1
    fi

    local ci
    ci=$(ci_result "$target")
    case $ci in
        success) ;;
        pending)
            say_once "$state_dir" "$target" "Waiting for CI on $short."
            return 0
            ;;
        *)
            say_once "$state_dir" "$target" "Not deploying $short: CI ended with '$ci'."
            return 0
            ;;
    esac

    echo "Deploying $short ($(git log -1 --format=%s "$target"))."
    bash "$repo_dir/deploy/maney-backup.sh" pre-deploy
    git merge --ff-only --quiet origin/main
    docker compose up -d --build --remove-orphans
    docker image prune -f > /dev/null
    docker builder prune -f --filter until=168h > /dev/null

    local status="" waited=0
    while (( waited < 600 )); do
        status=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$app_container" 2> /dev/null || true)
        [[ $status == healthy ]] && break
        sleep 10
        waited=$(( waited + 10 ))
    done
    if [[ $status != healthy ]]; then
        echo "error: $short is deployed but the app is '$status' after ${waited}s." >&2
        echo "Check: docker compose logs app. The database dump from just before is in /var/backups/maney." >&2
        return 1
    fi
    echo "Deployed $short: the app is healthy."
}

# Prints success, pending or the conclusion of the latest "CI" run for the commit (on a push).
ci_result() {
    local slug runs
    slug=$(git remote get-url origin | sed -E 's#^(https://github\.com/|git@github\.com:)##; s#\.git$##')
    runs=$(curl -fsS -H 'Accept: application/vnd.github+json' \
        "https://api.github.com/repos/$slug/actions/runs?head_sha=$1&event=push&per_page=20") || {
        echo pending
        return 0
    }
    jq -r '[.workflow_runs[] | select(.name == "CI")] | sort_by(.run_number) | last
        | if . == null then "pending"
          elif .status != "completed" then "pending"
          else .conclusion end' <<< "$runs"
}

# Logs a message only once per commit, so a failed or slow CI doesn't fill the journal.
say_once() {
    local file="$1/last-message" line="$2 $3"
    if [[ ! -f $file || $(cat "$file") != "$line" ]]; then
        echo "$3"
        printf '%s' "$line" > "$file"
    fi
}

# Everything runs from main, so bash has read the whole file before git merge changes it.
main "$@"; exit
