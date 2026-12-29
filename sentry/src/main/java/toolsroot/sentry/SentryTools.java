package toolsroot.sentry;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Read-only Sentry tools: cron monitors, check-ins, issues. */
@Component
public class SentryTools {

    private static final Logger log = LoggerFactory.getLogger(SentryTools.class);
    private static final int MAX_EVENT_CHARS = 8000;

    private final SentryClient client;

    public SentryTools(SentryClient client) {
        this.client = client;
    }

    @McpTool(description = "List the Sentry projects the token can see (slug, name, platform). "
            + "Use it to find the project slug for list_issues.")
    public CallToolResult list_projects() {
        return run("list_projects", () -> {
            JsonNode projects = client.listProjects();
            StringBuilder sb = new StringBuilder("| slug | name | platform |\n| --- | --- | --- |\n");
            for (JsonNode p : projects) {
                sb.append("| ").append(cell(p, "slug")).append(" | ").append(cell(p, "name"))
                        .append(" | ").append(cell(p, "platform")).append(" |\n");
            }
            return sb.toString();
        });
    }

    @McpTool(description = "List Sentry cron monitors with status per environment, last check-in and next expected "
            + "check-in. Filter by name or slug text, e.g. 'nightly' to see the nightly jobs.")
    public CallToolResult list_monitors(
            @McpToolParam(description = "Optional text filter, e.g. 'nightly' or 'import'. Blank = all monitors.",
                    required = false) String query) {
        return run("list_monitors", () -> {
            JsonNode monitors = client.listMonitors(query);
            StringBuilder sb = new StringBuilder(
                    "| monitor | environment | status | last check-in | next check-in |\n| --- | --- | --- | --- | --- |\n");
            for (JsonNode m : monitors) {
                appendMonitorRows(sb, m);
            }
            return sb.toString();
        });
    }

    @McpTool(description = "Get one Sentry cron monitor by slug (schedule, muted flag, status per environment). "
            + "Example slug: 'nightly-import-prod'.")
    public CallToolResult get_monitor(
            @McpToolParam(description = "Monitor slug, e.g. 'nightly-sync-prod'") String monitorSlug) {
        return run("get_monitor", () -> {
            JsonNode m = client.getMonitor(monitorSlug);
            StringBuilder sb = new StringBuilder();
            sb.append("Monitor: ").append(cell(m, "slug")).append(" (").append(cell(m, "name")).append(")\n")
                    .append("Status: ").append(cell(m, "status")).append(", muted: ")
                    .append(m.path("isMuted").asBoolean(false)).append("\n")
                    .append("Schedule: ").append(m.path("config").path("schedule").toString()).append("\n\n")
                    .append("| monitor | environment | status | last check-in | next check-in |\n")
                    .append("| --- | --- | --- | --- | --- |\n");
            appendMonitorRows(sb, m);
            return sb.toString();
        });
    }

    @McpTool(description = "List recent check-ins (runs) of a Sentry cron monitor, newest first: "
            + "status (ok, error, missed, timeout, in_progress), environment, time and duration.")
    public CallToolResult list_monitor_checkins(
            @McpToolParam(description = "Monitor slug, e.g. 'nightly-import-prod'") String monitorSlug,
            @McpToolParam(description = "Optional environment filter, e.g. 'int'", required = false)
            String environment,
            @McpToolParam(description = "Number of check-ins, 1-100. Default 20.", required = false)
            Integer limit) {
        return run("list_monitor_checkins", () -> {
            JsonNode checkIns = client.listCheckIns(monitorSlug, environment, limit == null ? 20 : limit);
            StringBuilder sb = new StringBuilder("| time | status | environment | duration (ms) |\n| --- | --- | --- | --- |\n");
            for (JsonNode c : checkIns) {
                sb.append("| ").append(cell(c, "dateCreated")).append(" | ").append(cell(c, "status"))
                        .append(" | ").append(cell(c, "environment")).append(" | ")
                        .append(cell(c, "duration")).append(" |\n");
            }
            return sb.toString();
        });
    }

    @McpTool(description = "List issues of a Sentry project, e.g. errors of one service. Supports the Sentry "
            + "search syntax, e.g. 'is:unresolved environment:int'.")
    public CallToolResult list_issues(
            @McpToolParam(description = "Project slug (see list_projects)") String project,
            @McpToolParam(description = "Sentry search query. Default 'is:unresolved'.", required = false)
            String query,
            @McpToolParam(description = "Time window, e.g. '24h', '7d', '14d'. Default 14d.", required = false)
            String statsPeriod,
            @McpToolParam(description = "Number of issues, 1-100. Default 20.", required = false)
            Integer limit) {
        return run("list_issues", () -> {
            String effectiveQuery = (query == null || query.isBlank()) ? "is:unresolved" : query;
            JsonNode issues = client.listIssues(project, effectiveQuery, statsPeriod, limit == null ? 20 : limit);
            StringBuilder sb = new StringBuilder(
                    "| id | short id | level | events | users | last seen | title |\n| --- | --- | --- | --- | --- | --- | --- |\n");
            for (JsonNode i : issues) {
                sb.append("| ").append(cell(i, "id")).append(" | ").append(cell(i, "shortId")).append(" | ")
                        .append(cell(i, "level")).append(" | ").append(cell(i, "count")).append(" | ")
                        .append(cell(i, "userCount")).append(" | ").append(cell(i, "lastSeen")).append(" | ")
                        .append(cell(i, "title")).append(" |\n");
            }
            return sb.toString();
        });
    }

    @McpTool(description = "Get the latest event of a Sentry issue: message, time, tags and the raw entries "
            + "(exception, stack trace), cut to 8000 characters.")
    public CallToolResult get_issue_latest_event(
            @McpToolParam(description = "Numeric issue id from list_issues") String issueId) {
        return run("get_issue_latest_event", () -> {
            String json = client.getLatestEvent(issueId).toPrettyString();
            return json.length() <= MAX_EVENT_CHARS
                    ? json
                    : json.substring(0, MAX_EVENT_CHARS) + "\n... (cut at " + MAX_EVENT_CHARS + " characters)";
        });
    }

    private CallToolResult run(String tool, ThrowingSupplier<String> body) {
        try {
            log.info("{} called", tool);
            return ToolResults.ok(body.get());
        } catch (Exception e) {
            log.error("{} failed", tool, e);
            return ToolResults.error("Error in " + tool + ": " + e.getMessage());
        }
    }

    private static void appendMonitorRows(StringBuilder sb, JsonNode monitor) {
        JsonNode environments = monitor.path("environments");
        if (!environments.isArray() || environments.isEmpty()) {
            sb.append("| ").append(cell(monitor, "slug")).append(" | - | ").append(cell(monitor, "status"))
                    .append(" | - | - |\n");
            return;
        }
        for (JsonNode env : environments) {
            sb.append("| ").append(cell(monitor, "slug")).append(" | ").append(cell(env, "name")).append(" | ")
                    .append(cell(env, "status")).append(" | ").append(cell(env, "lastCheckIn")).append(" | ")
                    .append(cell(env, "nextCheckIn")).append(" |\n");
        }
    }

    private static String cell(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return "-";
        }
        return value.asText().replace("|", "\\|").replace("\n", " ");
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }
}
