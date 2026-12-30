# tools-root

General-purpose tooling skeleton: MCP servers (Azure DevOps, Bitbucket, Metabase, OpenSearch, Sentry), an
anonymizer, Claude Code hooks, skills and a Docker setup.

This repo holds only generic code. Organisation-specific configuration, defaults and overrides belong
in a separate repo that you keep next to this one.

## Setup

Prerequisites: JDK 21, Docker (for the Claude container), a Claude account.

### Build

```
./gradlew build                 # compile and test all modules
./gradlew :ADO:bootJar          # build one MCP server jar (ADO/build/libs/ado-mcp-server.jar)
```

### MCP servers

Each server is a Spring Boot app (`ADO`, `bitbucket`, `metabase`, `opensearch`, `sentry`).
Start one with `./gradlew :<module>:bootRun` or `java -jar <module>/build/libs/<jar>`. Ports:
ADO 8768, bitbucket 8766, metabase 8767, opensearch 8769, sentry 8770.

Credentials live outside the repo, in `~/.config/tools-root/<module>-mcp.yaml`
(`ado-mcp.yaml`, `bitbucket-mcp.yaml`, `metabase-mcp.yaml`, `opensearch-mcp.yaml`, `sentry-mcp.yaml`).
Create the files with mode `600`. **A missing file is ignored without a warning**, so the server starts
without credentials and fails on the first call. Each `application.yaml` lists the keys it needs:

| Module | Keys |
|--------|------|
| ADO | `ADO_ORGANIZATION`, `ADO_PROJECT`, `ADO_TEAM`, `ADO_AREA_PATH`, `ADO_PAT`, `TIMELOG_*` |
| bitbucket | `BITBUCKET_WORKSPACE`, `BITBUCKET_EMAIL`, `BITBUCKET_API_TOKEN` |
| metabase | `METABASE_USERNAME`, `METABASE_<ENV>_BASE_URL`, `METABASE_<ENV>_PASSWORD` (envs: `INT`, `PREPROD`) |
| opensearch | `OPENSEARCH_USERNAME`, `OPENSEARCH_<ENV>_BASE_URL`, `OPENSEARCH_<ENV>_PASSWORD` |
| sentry | `SENTRY_BASE_URL`, `SENTRY_TOKEN`, `SENTRY_USERNAME`, `SENTRY_ORG` (optional) |

Example (`~/.config/tools-root/sentry-mcp.yaml`):

```yaml
SENTRY_TOKEN: '<your token>'
SENTRY_USERNAME: 'jdoe'
```

Create the tokens for your own account on each machine. Never copy these files between machines.

### Claude container

See `claude/docker/README.md`. In short: `cp claude/docker/.env.example claude/docker/.env`, edit it,
then run `claude/docker/claude.sh`. You log in to your own Claude account the first time.
Put organisation-specific compose overrides in another repo and pass them with `CLAUDE_COMPOSE_OVERRIDES`.

### Deny hook

`claude/hooks/deny_sensitive_access.py` confines Claude to the workspace you name in
`CLAUDE_SAFE_ROOTS` (absolute paths separated by `:`). Without it, only `~/.claude`, `/tmp` and
`/var/tmp` are allowed. Register the hook as a `PreToolUse` hook in your Claude settings and set the
variable in the same file:

```json
{
  "env": { "CLAUDE_SAFE_ROOTS": "/home/alice/workspace" },
  "hooks": { "PreToolUse": [ { "hooks": [ { "type": "command",
    "command": "python3 <path-to>/tools-root/claude/hooks/deny_sensitive_access.py" } ] } ] }
}
```

The hook is for Claude running on the host; the container does not use it. Test the hook with
`bash claude/hooks/test_deny_sensitive_access.sh`.

### Workspace files

Two files live in the workspace folder (the parent of `tools-root`), outside any repo. Create them once
per machine:

- `CLAUDE.md` imports the general working rules for Claude from `claude/CLAUDE.md`. Enabling the plugin
  does not load them. It needs this line:

  ```
  @tools-root/claude/CLAUDE.md
  ```

- `TODO.md` collects ideas that come up during a session, and anything you want to come back to later.
  You and Claude can both add to it. Do not commit it.

## Claude Code plugin: `tools-root`

`tools-root` is also a local Claude Code plugin marketplace (`tools-root`), and `claude/` is the
plugin `tools-root`. Claude Code only loads skills from `.claude/skills/`, `~/.claude/skills/` or
plugins, so skills kept here are shipped as a plugin.

```
tools-root/
├── .claude-plugin/marketplace.json   # marketplace "tools-root", lists plugin "tools-root" (source ./claude)
└── claude/                           # plugin root
    ├── .claude-plugin/plugin.json    # plugin "tools-root"
    ├── skills/                       # skills, e.g. skills/analyze/SKILL.md -> /tools-root:analyze
    └── hooks/
```

### Enable

Configure it in the workspace `.claude/settings.json`:

```json
{
  "extraKnownMarketplaces": {
    "tools-root": { "source": { "source": "directory", "path": "<path-to>/tools-root" } }
  },
  "enabledPlugins": { "tools-root@tools-root": true }
}
```

Or manually: `/plugin marketplace add <path-to>/tools-root`, then
`/plugin install tools-root@tools-root`.

The path must resolve inside the Claude container (`tools-root` mounted at the same location).

### Develop

- Validate: `claude plugin validate tools-root` and `claude plugin validate tools-root/claude`
- Edits apply on the next session or after `/reload-plugins`.
- Add a skill: create `claude/skills/<name>/SKILL.md`; it becomes `/tools-root:<name>`.
