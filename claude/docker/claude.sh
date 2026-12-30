#!/usr/bin/env bash
# Start the Claude container (if needed) and attach to Claude. Run on the host.
#
# Usage: claude.sh [--recreate] [claude args...]
#   --recreate   force-recreate the container (use after changing a compose file or token)
#   other args   passed to `claude` (e.g. --resume)
#
# Env: CLAUDE_COMPOSE_OVERRIDES  colon-separated extra compose files (merged after the base file)
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[[ -f "$here/.env" ]] || { echo "claude.sh: $here/.env is missing; copy .env.example to .env and edit it" >&2; exit 1; }
files=(-f "$here/docker-compose.yaml")

if [[ -n "${CLAUDE_COMPOSE_OVERRIDES:-}" ]]; then
  IFS=':' read -r -a overrides <<< "$CLAUDE_COMPOSE_OVERRIDES"
  for f in "${overrides[@]}"; do
    [[ -f "$f" ]] || { echo "claude.sh: override file not found: $f" >&2; exit 1; }
    files+=(-f "$f")
  done
fi

up_args=(-d)
if [[ "${1:-}" == "--recreate" ]]; then
  up_args+=(--force-recreate)
  shift
fi

docker info >/dev/null 2>&1 || { echo "claude.sh: the Docker daemon is not reachable" >&2; exit 1; }

docker compose "${files[@]}" up "${up_args[@]}"
exec docker exec -it claude-workspace claude "$@"
