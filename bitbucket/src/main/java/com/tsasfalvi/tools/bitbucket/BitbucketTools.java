package com.tsasfalvi.tools.bitbucket;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.mcp.annotation.McpTool;
import org.springaicommunity.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class BitbucketTools {

    private static final Logger log = LoggerFactory.getLogger(BitbucketTools.class);
    private static final Set<String> VALID_STATES = Set.of("OPEN", "MERGED", "DECLINED", "SUPERSEDED");

    private final BitbucketClient bitbucketClient;

    public BitbucketTools(BitbucketClient bitbucketClient) {
        this.bitbucketClient = bitbucketClient;
    }

    @McpTool(description = "Retrieve a Bitbucket Cloud pull request by its ID. Returns title, author, state, " +
            "source/target branches, reviewers, description, and the PR web link.")
    public String get_pull_request(
            @McpToolParam(description = "Numeric pull request ID") int pullRequestId,
            @McpToolParam(description = "Repository slug (required, e.g. 'my-repo')")
            String repoSlug) {
        String repo = "(unresolved)";
        try {
            repo = requireRepo(repoSlug);
            log.info("get_pull_request called for {}/#{}", repo, pullRequestId);
            JsonNode pr = bitbucketClient.getPullRequest(repo, pullRequestId);
            log.info("get_pull_request {}/#{} found: '{}'", repo, pullRequestId, pr.path("title").asText(""));
            return formatPullRequest(repo, pr);
        } catch (Exception e) {
            log.error("get_pull_request {}/#{} failed", repo, pullRequestId, e);
            return "Error retrieving pull request " + repo + "/#" + pullRequestId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "List pull requests in a Bitbucket Cloud repository. Returns a markdown list of PRs " +
            "matching the given state (OPEN, MERGED, DECLINED, SUPERSEDED — default OPEN) and optional BBQL query.")
    public String list_pull_requests(
            @McpToolParam(description = "PR state: OPEN, MERGED, DECLINED, SUPERSEDED. Blank defaults to OPEN.")
            String state,
            @McpToolParam(description = "Optional BBQL query. Filterable author fields are identity-only: " +
                    "author.nickname (Bitbucket nickname, NOT display name), author.uuid, author.account_id. " +
                    "Other filterable fields: state, title (contains '...'), created_on, updated_on. " +
                    "Example: author.nickname=\"tamas.sasfalvi\". Blank = no filter.")
            String query,
            @McpToolParam(description = "Repository slug (required)")
            String repoSlug) {
        String repo = "(unresolved)";
        String effectiveState = (state == null || state.isBlank()) ? "OPEN" : state.trim().toUpperCase();
        try {
            repo = requireRepo(repoSlug);
            if (!VALID_STATES.contains(effectiveState)) {
                throw new IllegalArgumentException("state must be one of " + VALID_STATES
                        + " (got '" + effectiveState + "')");
            }
            log.info("list_pull_requests called for {} state={} query='{}'", repo, effectiveState, query);
            JsonNode page = bitbucketClient.listPullRequests(repo, effectiveState, query);
            JsonNode values = page.path("values");
            if (!values.isArray() || values.isEmpty()) {
                log.info("list_pull_requests {}: no PRs found", repo);
                return "No pull requests found in " + repo + " (state=" + effectiveState + ")";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("# Pull requests in ").append(repo).append(" (state=").append(effectiveState).append(")\n\n");
            for (JsonNode pr : values) {
                int id = pr.path("id").asInt();
                String title = pr.path("title").asText("");
                String prState = pr.path("state").asText("");
                String author = pr.path("author").path("display_name").asText("Unknown");
                String src = pr.path("source").path("branch").path("name").asText("");
                String dst = pr.path("destination").path("branch").path("name").asText("");
                sb.append("- **#").append(id).append("** ").append(title)
                        .append(" [").append(prState).append("]")
                        .append(" — ").append(author)
                        .append(" (").append(src).append(" → ").append(dst).append(")\n");
            }
            sb.append(pageInfoLine(page, values.size(), "pull requests"));
            log.info("list_pull_requests {}: returned {} PRs (more={})",
                    repo, values.size(), !page.path("next").isMissingNode() && !page.path("next").isNull());
            return sb.toString();
        } catch (Exception e) {
            log.error("list_pull_requests {} failed", repo, e);
            return "Error listing pull requests in " + repo + ": " + e.getMessage();
        }
    }

    @McpTool(description = "List pull requests authored by a specific Bitbucket Cloud user across ALL repositories " +
            "they can see in the workspace. The user identifier is passed through to Bitbucket's " +
            "/2.0/pullrequests/{selected_user} endpoint — typically a UUID in curly braces " +
            "(e.g. '{12345678-...}'), an account_id (e.g. 'account_id:557058:abc...'), a username/nickname, " +
            "or an email. Must be exact — no pattern/wildcard matching. Returns a markdown list including the " +
            "repo each PR belongs to.")
    public String list_pull_requests_by_user(
            @McpToolParam(description = "Exact Bitbucket user identifier: UUID in '{...}', 'account_id:...', " +
                    "username/nickname, or email.")
            String user,
            @McpToolParam(description = "PR state: OPEN, MERGED, DECLINED, SUPERSEDED. Blank defaults to OPEN.")
            String state) {
        String effectiveState = (state == null || state.isBlank()) ? "OPEN" : state.trim().toUpperCase();
        try {
            if (user == null || user.isBlank()) {
                throw new IllegalArgumentException("user is required");
            }
            if (!VALID_STATES.contains(effectiveState)) {
                throw new IllegalArgumentException("state must be one of " + VALID_STATES
                        + " (got '" + effectiveState + "')");
            }
            String userTrimmed = user.trim();
            log.info("list_pull_requests_by_user called for user='{}' state={}", userTrimmed, effectiveState);
            JsonNode page = bitbucketClient.listPullRequestsByUser(userTrimmed, effectiveState);
            JsonNode values = page.path("values");
            if (!values.isArray() || values.isEmpty()) {
                log.info("list_pull_requests_by_user user='{}': no PRs found", userTrimmed);
                return "No pull requests found for user '" + userTrimmed + "' (state=" + effectiveState + ")";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("# Pull requests by ").append(userTrimmed)
                    .append(" (state=").append(effectiveState).append(")\n\n");
            for (JsonNode pr : values) {
                int id = pr.path("id").asInt();
                String title = pr.path("title").asText("");
                String prState = pr.path("state").asText("");
                String author = pr.path("author").path("display_name").asText("Unknown");
                String src = pr.path("source").path("branch").path("name").asText("");
                String dst = pr.path("destination").path("branch").path("name").asText("");
                String repo = pr.path("destination").path("repository").path("full_name").asText("");
                if (repo.isEmpty()) {
                    repo = pr.path("destination").path("repository").path("name").asText("(unknown repo)");
                }
                sb.append("- **").append(repo).append("#").append(id).append("** ").append(title)
                        .append(" [").append(prState).append("]")
                        .append(" — ").append(author)
                        .append(" (").append(src).append(" → ").append(dst).append(")\n");
            }
            sb.append(pageInfoLine(page, values.size(), "pull requests"));
            log.info("list_pull_requests_by_user user='{}': returned {} PRs (more={})",
                    userTrimmed, values.size(),
                    !page.path("next").isMissingNode() && !page.path("next").isNull());
            return sb.toString();
        } catch (Exception e) {
            log.error("list_pull_requests_by_user user='{}' failed", user, e);
            return "Error listing pull requests for user '" + user + "': " + e.getMessage();
        }
    }

    @McpTool(description = "Get a summary of changed files in a Bitbucket Cloud pull request. Returns each file's " +
            "path, change type (added/modified/removed/renamed), and +added/-removed line counts. Use this first, " +
            "then fetch full diffs file-by-file with get_pull_request_file_diff.")
    public String get_pull_request_diff_summary(
            @McpToolParam(description = "Numeric pull request ID") int pullRequestId,
            @McpToolParam(description = "Repository slug (required)")
            String repoSlug) {
        String repo = "(unresolved)";
        try {
            repo = requireRepo(repoSlug);
            log.info("get_pull_request_diff_summary called for {}/#{}", repo, pullRequestId);
            JsonNode diffstat = bitbucketClient.getPullRequestDiffstat(repo, pullRequestId);
            StringBuilder sb = new StringBuilder();
            sb.append("# Diff summary for ").append(repo).append(" PR #").append(pullRequestId).append("\n\n");
            JsonNode files = diffstat.path("values");
            int totalAdded = 0, totalRemoved = 0;
            if (files.isArray() && !files.isEmpty()) {
                for (JsonNode entry : files) {
                    String status = entry.path("status").asText("modified");
                    int added = entry.path("lines_added").asInt(0);
                    int removed = entry.path("lines_removed").asInt(0);
                    totalAdded += added;
                    totalRemoved += removed;
                    String path = entry.path("new").path("path").asText(entry.path("old").path("path").asText(""));
                    sb.append("- [").append(status).append("] ").append(path)
                            .append(" (+").append(added).append("/-").append(removed).append(")\n");
                }
                sb.append("\n**Totals:** ").append(files.size()).append(" files, +")
                        .append(totalAdded).append("/-").append(totalRemoved).append(" lines\n");
            } else {
                sb.append("(no file changes reported)\n");
                StringBuilder topKeys = new StringBuilder();
                diffstat.fieldNames().forEachRemaining(n -> {
                    if (topKeys.length() > 0) topKeys.append(",");
                    topKeys.append(n);
                });
                String raw = diffstat.toString();
                log.warn("get_pull_request_diff_summary {}/#{}: empty diffstat — valuesPresent={} valuesIsArray={} " +
                                "topLevelKeys=[{}] rawLen={} rawPreview={}",
                        repo, pullRequestId,
                        !diffstat.path("values").isMissingNode(),
                        files.isArray(),
                        topKeys,
                        raw.length(),
                        raw.length() > 500 ? raw.substring(0, 500) + "..." : raw);
            }
            sb.append(pageInfoLine(diffstat, files.isArray() ? files.size() : 0, "files"));
            log.info("get_pull_request_diff_summary {}/#{}: {} files", repo, pullRequestId, files.size());
            return sb.toString();
        } catch (Exception e) {
            log.error("get_pull_request_diff_summary {}/#{} failed", repo, pullRequestId, e);
            return "Error retrieving diff summary for " + repo + "/#" + pullRequestId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "Get the unified diff for a single file in a Bitbucket Cloud pull request. The path must " +
            "match a path returned by get_pull_request_diff_summary (use the 'new' path for added/modified files, " +
            "the 'old' path for removed files). Returned in a fenced ```diff block.")
    public String get_pull_request_file_diff(
            @McpToolParam(description = "Numeric pull request ID") int pullRequestId,
            @McpToolParam(description = "File path (e.g. 'src/main/java/Foo.java'). Must match a path from the diff summary.")
            String path,
            @McpToolParam(description = "Repository slug (required)")
            String repoSlug) {
        String repo = "(unresolved)";
        try {
            repo = requireRepo(repoSlug);
            if (path == null || path.isBlank()) {
                throw new IllegalArgumentException("path is required");
            }
            log.info("get_pull_request_file_diff called for {}/#{} path='{}'", repo, pullRequestId, path);
            String diff = bitbucketClient.getPullRequestFileDiff(repo, pullRequestId, path);
            log.info("get_pull_request_file_diff {}/#{} path='{}': {} bytes",
                    repo, pullRequestId, path, diff.length());
            if (diff.isEmpty()) {
                return "No diff content for " + path + " in " + repo + " PR #" + pullRequestId
                        + " (path may not match a changed file).";
            }
            return "# Diff for " + path + " in " + repo + " PR #" + pullRequestId + "\n\n"
                    + "```diff\n" + diff + "\n```\n";
        } catch (Exception e) {
            log.error("get_pull_request_file_diff {}/#{} path='{}' failed", repo, pullRequestId, path, e);
            return "Error retrieving file diff for " + repo + "/#" + pullRequestId + " path '" + path + "': "
                    + e.getMessage();
        }
    }

    @McpTool(description = "Retrieve comments on a Bitbucket Cloud pull request. Returns a list of comments " +
            "with author, date, and text. Excludes deleted comments.")
    public String get_pull_request_comments(
            @McpToolParam(description = "Numeric pull request ID") int pullRequestId,
            @McpToolParam(description = "Repository slug (required)")
            String repoSlug) {
        String repo = "(unresolved)";
        try {
            repo = requireRepo(repoSlug);
            log.info("get_pull_request_comments called for {}/#{}", repo, pullRequestId);
            JsonNode page = bitbucketClient.getPullRequestComments(repo, pullRequestId);
            JsonNode values = page.path("values");
            int total = values.isArray() ? values.size() : 0;
            int rendered = 0;
            StringBuilder sb = new StringBuilder();
            sb.append("# Comments for ").append(repo).append(" PR #").append(pullRequestId).append("\n\n");
            if (values.isArray()) {
                for (JsonNode c : values) {
                    if (c.path("deleted").asBoolean(false)) continue;
                    String author = c.path("user").path("display_name").asText("Unknown");
                    String date = c.path("created_on").asText("");
                    String text = c.path("content").path("raw").asText("");
                    JsonNode inline = c.path("inline");
                    sb.append("## ").append(author);
                    if (!date.isEmpty()) sb.append(" — ").append(date);
                    if (!inline.isMissingNode() && !inline.isNull()) {
                        sb.append(" (inline on ").append(inline.path("path").asText(""));
                        int line = inline.path("to").asInt(-1);
                        if (line < 0) line = inline.path("from").asInt(-1);
                        if (line >= 0) sb.append(":").append(line);
                        sb.append(")");
                    }
                    sb.append("\n\n").append(text).append("\n\n");
                    rendered++;
                }
            }
            if (rendered == 0) {
                log.info("get_pull_request_comments {}/#{}: no comments", repo, pullRequestId);
                return "No comments found for " + repo + " PR #" + pullRequestId;
            }
            sb.append(pageInfoLine(page, total, "comments"));
            log.info("get_pull_request_comments {}/#{}: {} comments ({} total, {} deleted skipped, more={})",
                    repo, pullRequestId, rendered, total, total - rendered,
                    !page.path("next").isMissingNode() && !page.path("next").isNull());
            return sb.toString();
        } catch (Exception e) {
            log.error("get_pull_request_comments {}/#{} failed", repo, pullRequestId, e);
            return "Error retrieving comments for " + repo + "/#" + pullRequestId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "Add a general (non-inline) comment to a Bitbucket Cloud pull request. The text is " +
            "posted as Markdown ('raw' content). Returns confirmation with the new comment ID.")
    public String add_pull_request_comment(
            @McpToolParam(description = "Numeric pull request ID") int pullRequestId,
            @McpToolParam(description = "Comment body (Markdown)") String text,
            @McpToolParam(description = "Repository slug (required)")
            String repoSlug) {
        String repo = "(unresolved)";
        try {
            repo = requireRepo(repoSlug);
            log.info("add_pull_request_comment called for {}/#{}", repo, pullRequestId);
            JsonNode created = bitbucketClient.addPullRequestComment(repo, pullRequestId, text);
            int id = created.path("id").asInt();
            String author = created.path("user").path("display_name").asText("");
            String date = created.path("created_on").asText("");
            log.info("add_pull_request_comment {}/#{}: created comment #{}", repo, pullRequestId, id);
            return "Comment #" + id + " added to " + repo + " PR #" + pullRequestId
                    + (author.isEmpty() ? "" : " by " + author)
                    + (date.isEmpty() ? "" : " at " + date);
        } catch (Exception e) {
            log.error("add_pull_request_comment {}/#{} failed", repo, pullRequestId, e);
            return "Error adding comment to " + repo + "/#" + pullRequestId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "Add an inline (line-anchored) comment to a Bitbucket Cloud pull request. " +
            "The comment is attached to a specific line in a specific file in the destination/new revision. " +
            "Use get_pull_request_diff_summary to discover valid file paths.")
    public String add_pull_request_inline_comment(
            @McpToolParam(description = "Numeric pull request ID") int pullRequestId,
            @McpToolParam(description = "File path (must match a path from the diff summary)") String path,
            @McpToolParam(description = "Line number in the new (destination) revision") int line,
            @McpToolParam(description = "Comment body (Markdown)") String text,
            @McpToolParam(description = "Repository slug (required)") String repoSlug) {
        String repo = "(unresolved)";
        try {
            repo = requireRepo(repoSlug);
            if (path == null || path.isBlank()) {
                throw new IllegalArgumentException("path is required");
            }
            if (line <= 0) {
                throw new IllegalArgumentException("line must be a positive 1-indexed line number");
            }
            log.info("add_pull_request_inline_comment called for {}/#{} {}:{}",
                    repo, pullRequestId, path, line);
            JsonNode created = bitbucketClient.addPullRequestInlineComment(repo, pullRequestId, path, line, text);
            int id = created.path("id").asInt();
            String author = created.path("user").path("display_name").asText("");
            log.info("add_pull_request_inline_comment {}/#{} {}:{}: created comment #{}",
                    repo, pullRequestId, path, line, id);
            return "Inline comment #" + id + " added to " + repo + " PR #" + pullRequestId
                    + " on " + path + ":" + line
                    + (author.isEmpty() ? "" : " by " + author);
        } catch (Exception e) {
            log.error("add_pull_request_inline_comment {}/#{} {}:{} failed",
                    repo, pullRequestId, path, line, e);
            return "Error adding inline comment to " + repo + "/#" + pullRequestId
                    + " on " + path + ":" + line + ": " + e.getMessage();
        }
    }

    private String requireRepo(String repoSlug) {
        if (repoSlug == null || repoSlug.isBlank()) {
            throw new IllegalArgumentException("repoSlug is required");
        }
        return repoSlug.trim();
    }

    private String pageInfoLine(JsonNode page, int returned, String label) {
        JsonNode next = page.path("next");
        if (next.isMissingNode() || next.isNull() || next.asText("").isEmpty()) {
            return "";
        }
        int totalSize = page.path("size").asInt(-1);
        int currentPage = page.path("page").asInt(-1);
        StringBuilder s = new StringBuilder("\n_⚠ More results available beyond this page");
        if (totalSize > 0) {
            s.append(" (showing ").append(returned).append(" of ~").append(totalSize).append(" ").append(label);
            if (currentPage > 0) s.append(", page ").append(currentPage);
            s.append(")");
        }
        s.append(". Narrow the query to see all results._\n");
        return s.toString();
    }

    private String formatPullRequest(String repo, JsonNode pr) {
        int id = pr.path("id").asInt();
        String title = pr.path("title").asText("");
        String state = pr.path("state").asText("");
        String author = pr.path("author").path("display_name").asText("Unknown");
        String src = pr.path("source").path("branch").path("name").asText("");
        String dst = pr.path("destination").path("branch").path("name").asText("");
        String description = pr.path("description").asText("");
        String htmlLink = pr.path("links").path("html").path("href").asText("");

        StringBuilder sb = new StringBuilder();
        sb.append("# PR #").append(id).append(": ").append(title).append("\n\n");
        sb.append("**Repository:** ").append(repo).append("\n");
        sb.append("**State:** ").append(state).append("\n");
        sb.append("**Author:** ").append(author).append("\n");
        sb.append("**Source:** ").append(src).append("\n");
        sb.append("**Target:** ").append(dst).append("\n");

        JsonNode reviewers = pr.path("reviewers");
        if (reviewers.isArray() && !reviewers.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (JsonNode r : reviewers) {
                if (names.length() > 0) names.append(", ");
                names.append(r.path("display_name").asText(""));
            }
            sb.append("**Reviewers:** ").append(names).append("\n");
        }

        if (!htmlLink.isEmpty()) sb.append("**Link:** ").append(htmlLink).append("\n");

        if (!description.isEmpty()) {
            sb.append("\n## Description\n").append(description).append("\n");
        }
        return sb.toString();
    }
}
