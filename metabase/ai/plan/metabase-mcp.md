# Metabase SQL-catalog MCP server

## Context

You want an SSE MCP server, modeled on the existing `bitbucket` module, that lets Claude run **pre-approved, named** SQL queries against Metabase-backed databases (int and preprod) instead of arbitrary SQL. Metabase's `/api/dataset` endpoint will run any native SQL a caller sends, so the safety boundary has to live in this new server: it must only ever forward SQL that came from a curated catalog file, selected by `(environment, service, queryName)` + typed parameters — never a raw query string from the model.

## Reference: existing pattern (`tools-root/bitbucket`)

- Gradle submodule, package `toolsroot.bitbucket`, classes: `BitbucketMcpServerApplication` (`@SpringBootApplication`), `BitbucketTools` (`@Component`, methods annotated `@McpTool`/`@McpToolParam` from `org.springaicommunity.mcp.annotation`), `BitbucketClient` (`@Component`, raw `HttpClient` calls).
- `build.gradle.kts`: `spring-boot-starter-web` + `springAiMcpServerWebMvc` (no `stdio: true`) ⇒ SSE transport, exposed at `http://localhost:<port>/sse`.
- `application.yaml`: `server.port: 8766`, `spring.ai.mcp.server.name: bitbucket`, `annotation-scanner.enabled: true`, and `spring.config.import: 'optional:file:${user.home}/.config/tools-root/bitbucket-mcp.yaml'` supplying real secrets (`BITBUCKET_WORKSPACE`, `BITBUCKET_EMAIL`, `BITBUCKET_API_TOKEN`) injected via `@Value`.
- ADO module (`tools-root/ADO`) is the same layout but stdio-based (`spring.ai.mcp.server.stdio: true`, `web-application-type: none`) — confirms web-starter + no-stdio = SSE.
- No existing named-query catalog pattern elsewhere in the repo — this is new.

## New module: `tools-root/metabase`

Package `toolsroot.metabase`, same submodule shape as `bitbucket`:

```
metabase/build.gradle.kts
metabase/src/main/java/toolsroot/metabase/
    MetabaseMcpServerApplication.java   (@SpringBootApplication)
    MetabaseTools.java                  (@Component, @McpTool methods)
    MetabaseClient.java                 (@Component, session auth + /api/dataset calls)
    QueryCatalog.java                   (@Component, loads/validates catalog YAML at startup)
    model/  (Environment enum, ServiceConfig, QueryDefinition, QueryParam records)
metabase/src/main/resources/
    application.yaml
    query-catalog-example.yaml          (format documentation only — never read at runtime)
metabase/src/test/java/...
```

Add `metabase` to root `settings.gradle.kts` includes, same as `bitbucket`/`ADO`.

### `application.yaml`

```yaml
server:
  port: 8767
spring:
  ai:
    mcp:
      server:
        name: metabase
        annotation-scanner:
          enabled: true
  config:
    import:
      - 'optional:file:${user.home}/.config/tools-root/metabase-mcp.yaml'
metabase:
  external-catalog-path: '${user.home}/.config/tools-root/metabase-query-catalog.yaml'
```

Port `8767` (next free after bitbucket's `8766`; verify no other module already claims it before implementing).

### Credentials (`~/.config/tools-root/metabase-mcp.yaml`, user-managed, not touched by Claude)

One username, per-environment base URL + password (same convention as `bitbucket`/`ADO`):

```yaml
METABASE_USERNAME: jdoe
METABASE_INT_BASE_URL: https://metabase.int.kkeu.de
METABASE_INT_PASSWORD: <secret>
METABASE_PREPROD_BASE_URL: https://metabase.preprod.kkeu.de
METABASE_PREPROD_PASSWORD: <secret>
```

`MetabaseClient` calls `POST {baseUrl}/api/session` with `{username, password}` on first use per environment, caches the returned session token in memory, and re-authenticates on a 401 from `/api/dataset`. This file lives outside `~/Projects_AI`, so Claude cannot read/write it directly — you manage it yourself; the Spring process reads it at runtime.

**JSON-safe credential encoding:** the session request body must be built by serializing a small record (e.g. `record SessionRequest(String username, String password) {}`) through Jackson's `ObjectMapper`, never via manual string concatenation like `"{\"username\":\"" + u + "\"}"`. A password containing `"`, `\`, or other JSON-significant characters must come out correctly escaped (e.g. `"` → `\"`) — a hand-built string would silently corrupt or break the request. Same rule applies anywhere else a credential/value is embedded in a request body (e.g. the `parameters` array sent to `/api/dataset`).

### Query catalog (`~/.config/tools-root/metabase-query-catalog.yaml`, external, mandatory — no bundled catalog)

There is **no local/bundled catalog loaded at runtime**. `QueryCatalog` reads only `metabase.external-catalog-path` (default `~/.config/tools-root/metabase-query-catalog.yaml`) and fails fast at startup with a clear error if that file doesn't exist. Structure of the real file:

Parameterized queries use Metabase's native "template-tags" mechanism (not string concatenation, so Metabase does the escaping):

```yaml
      - name: item_by_code
        description: Look up item rows for a code and owner.
        sql: "select * from item where owner_id = {{ownerId}} and item_code = {{itemCode}}"
        params:
          - name: ownerId
            type: number
            description: SGE/company number, e.g. 63
          - name: itemCode
            type: string
            description: "Item code, format {baseCode}_{variant}"
```

For the "read-only guard" you approved, `QueryCatalog` **rejects the whole file at boot** if any `sql` does not start with `select` or `with` (case-insensitive, after trimming comments/whitespace) — fail fast rather than silently skip.

Each becomes a catalog entry with `{{param}}`-style placeholders per the template-tags mechanism above; exploratory/debug-only queries (e.g. the dynamic multi-table `DECLARE @sql` scan, the commented-out variants) are dropped rather than force-fit into the catalog. Exact SQL text and param types to be finalized during implementation — this list fixes the *set and shape* of the seed queries, not the final wording.

`MetabaseClient.runQuery(...)` builds the Metabase payload as:
```json
{
  "database": <resolved db id>,
  "type": "native",
  "native": {
    "query": "<catalog sql>",
    "template-tags": { "<param>": {"id": "<uuid>", "name": "<param>", "display-name": "<param>", "type": "text|number|date"} }
  },
  "parameters": [ {"type": "category", "target": ["variable", ["template-tag", "<param>"]], "value": "<user value>"} ]
}
```

### MCP tools exposed (`MetabaseTools`)

1. `list_environments()` → `["int", "preprod"]`.
2. `list_services(environment)` → service names + resolved database id for that environment, from the catalog.
3. `list_queries(service)` → for each catalog entry under that service: name, description, param list (name/type/description). No SQL text returned (keeps prompts focused; SQL stays server-side).
4. `run_query(environment, service, queryName, params: Map<String,String>)` → resolves `(service, environment)` → database id, looks up `queryName` in the catalog (404-style error if missing), calls `MetabaseClient`, and returns a markdown table (or JSON) built from the `/api/dataset` response's `rows`/`cols` — mirroring how `BitbucketTools` formats results as markdown strings today.

No tool ever accepts a raw SQL string or a raw database id — only catalog-known service/query names, keeping "no ad-hoc SQL" true structurally, not just by convention.

### Defensive measures

1. **Row limit — max 100.** Added to every `/api/dataset` request as Metabase's own `constraints` field: `"constraints": {"max-results": 100, "max-results-bare-rows": 100}`. Enforced by Metabase itself, not by fetching everything and truncating client-side.
2. **Single-statement guard.** At catalog load, in addition to the SELECT/WITH-prefix check, reject any `sql` containing a `;` other than a single trailing one — blocks stacked statements from ever entering the catalog.
3. **Param whitelist + type validation.** `run_query` rejects any supplied param name not declared for that query, and validates each value against its declared `type` (e.g. `number` must parse as numeric) before building the `template-tags`/`parameters` payload.
4. **HTTP timeout.** `MetabaseClient` sets a request timeout (e.g. 30s) on calls to `/api/session` and `/api/dataset` so a heavy query can't hang the server indefinitely.
5. **Audit log.** Every `run_query` call (timestamp, environment, service, query name, params — no results) is logged to `metabase/logs/metabase-mcp-server.log` (same logging setup as bitbucket's `logback-spring.xml`), giving a durable trail of what was actually executed.

6. **Rate limit.** Cap `run_query` at N calls per minute per environment (e.g. 20/min, simple in-memory sliding-window counter in `MetabaseTools`/`MetabaseClient`) — bounds the blast radius if something loops, returns a clear error once exceeded rather than hammering Metabase.

Deliberately deferred: a **read-only Metabase account** distinct from your personal login, which would back the app-level SELECT-only guard with a DB-level permission — skipped for now per your instruction, revisit later if desired.

### Claude Code registration

`~/.claude.json` is outside this session's readable roots, so you'll need to register the SSE endpoint yourself (same as however `bitbucket` is currently registered), pointing at `http://localhost:8767/sse` once the server is running (`./gradlew :metabase:bootRun` or the built jar, same as bitbucket).

## Verification

1. `./gradlew :metabase:build` compiles and the catalog-validation unit tests (missing file, non-SELECT statement, multi-statement) pass.
2. Confirm the server refuses to start with a clear error when `~/.config/tools-root/metabase-query-catalog.yaml` doesn't exist yet.
3. Create that file (seed content above), confirm `POST /api/session` auth succeeds against int using your `~/.config/tools-root/metabase-mcp.yaml`.
4. Call `list_environments`, `list_services("int")`, `list_queries("service-name")`, then `run_query("int", "service-name", "current_timestamp", {})` and confirm it returns a timestamp row matching the example in the request.
5. Repeat `run_query` against preprod to confirm per-environment base URL/db-id resolution works.
6. Confirm a deliberately-bad catalog entry (non-SELECT SQL) fails server startup with a clear error.
