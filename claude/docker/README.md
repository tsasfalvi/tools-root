# Claude workspace container

Runs Claude Code in a container with your workspace (`WORKSPACE` in `.env`) bind-mounted at the same absolute path.
Only the Claude login is inside (named volume `claude-config`); no SSH/AWS keys, no host `~/.claude`. Extra access (for example a read-only token for one repo) is added with a compose override file passed as a second `-f` (`docker compose -f docker-compose.yaml -f <override>.yaml up -d --force-recreate`). A plain `docker compose up` ignores it.
Normal permission prompts apply.

## Setup
```
cd tools-root/claude/docker
cp .env.example .env    # then set WORKSPACE, USERNAME, HOST_UID, HOST_GID (`id -u`, `id -g`)
```
`.env` is git-ignored. Compose reads it from this directory.

## Use
Either run `./claude.sh [--recreate] [claude args]`. It starts the container if needed and attaches to Claude.
Extra compose files go in `CLAUDE_COMPOSE_OVERRIDES` (colon-separated). Or use the commands:
```
cd tools-root/claude/docker
docker compose up -d --build              # start the container (named claude-workspace)
docker exec -it claude-workspace claude   # Claude (log in once; persisted in the volume)
docker exec -it claude-workspace bash     # shell, any number of terminals
docker compose down                       # stop; volumes (login, caches) are kept
```

## Notes
- git push/fetch over SSH and `aws` do not work inside (no keys) — do those on the host. HTTPS access to a private repo works only if an override grants it.
- Image: Ubuntu 26.04, Node, Java 21, Maven, git, ripgrep, jq, python3, Claude CLI. Maven/Gradle caches are volumes.
- The container user is named `USERNAME` and has `HOST_UID`/`HOST_GID` (the renamed base-image `ubuntu` user, UID/GID 1000). Use 1000 on the host, or adjust the Dockerfile. There is no sudo.
  Volumes created by an earlier image (UID 1001) need a one-time re-own:
  `for v in claude-config m2-cache gradle-cache; do docker run --rm -v claude-workspace_$v:/v ubuntu:26.04 chown -R 1000:1000 /v; done`
- The host hook/settings in `~/.claude` are not used inside; the container is the boundary.
- Settings kept in the repo: `managed/` (`managed-settings.json`, `statusline.sh`) is mounted read-only at `/etc/claude-code`.
  It overrides user and project settings and does not depend on the `claude-config` volume.
  If the status line disappears after switching branches, run `./claude.sh --recreate`.
  `:ro` is not a security boundary: the same files are writable through the workspace mount.
- Claude can edit workspace files that you run on the host (`claude.sh`, the compose file, `gradlew`, `.git/hooks`).
  Review changes before running them there.
- After changing the Dockerfile, run `docker compose up -d --build` to recreate the container.
- If credentials can't be saved, the named volumes were created root-owned: `docker compose down`,
  `docker volume rm claude-workspace_claude-config claude-workspace_m2-cache claude-workspace_gradle-cache`, then up again.
