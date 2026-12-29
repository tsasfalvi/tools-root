package toolsroot.ado;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;


@Component
public class AdoTools {

    private static final Logger log = LoggerFactory.getLogger(AdoTools.class);

    private final AdoClient adoClient;
    private final TimeLogClient timeLogClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /** Zone in which my_changed_work_items decides what "a day" is (worklogs are per local day). */
    private ZoneId zone = ZoneId.systemDefault();

    void setZone(ZoneId zone) {
        this.zone = zone;
    }

    public AdoTools(AdoClient adoClient, TimeLogClient timeLogClient) {
        this.adoClient = adoClient;
        this.timeLogClient = timeLogClient;
    }

    @McpTool(description = "Retrieve an Azure DevOps (ADO) work item by its ID. Returns title, type, state, description, acceptance criteria, assigned to, iteration, area, and relations.")
    public String get_work_item(@McpToolParam(description = "The numeric work item ID") int workItemId) {
        log.info("get_work_item called for #{}", workItemId);
        try {
            JsonNode root = adoClient.getWorkItem(workItemId);
            log.debug("get_work_item #{} ADO response: {}", workItemId, root);
            JsonNode fields = root.path("fields");
            log.info("get_work_item #{} found: {} '{}'",
                    workItemId, field(fields, "System.WorkItemType"), field(fields, "System.Title"));
            return formatWorkItem(workItemId, root);
        } catch (Exception e) {
            log.error("get_work_item #{} failed", workItemId, e);
            return "Error retrieving work item " + workItemId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "Retrieve multiple Azure DevOps (ADO) work items by their IDs in a single batch call. " +
            "Returns the same details as get_work_item for each item (title, type, state, description, acceptance " +
            "criteria, assigned to, iteration, area, relations), separated by '---'. Prefer this over multiple " +
            "get_work_item calls when building context from several related tickets. Missing IDs are silently " +
            "omitted from the response.")
    public String get_work_items(@McpToolParam(description = "The list of numeric work item IDs") List<Integer> workItemIds) {
        int requested = workItemIds == null ? 0 : workItemIds.size();
        log.info("get_work_items called for {} IDs: {}", requested, workItemIds);
        if (workItemIds == null || workItemIds.isEmpty()) {
            throw new IllegalArgumentException("workItemIds is empty.");
        }
        try {
            StringBuilder sb = new StringBuilder();
            int chunkSize = 200;
            int found = 0;
            for (int i = 0; i < workItemIds.size(); i += chunkSize) {
                List<Integer> chunk = workItemIds.subList(i, Math.min(i + chunkSize, workItemIds.size()));
                JsonNode batch = adoClient.getWorkItemsBatchExpanded(chunk);
                for (JsonNode item : batch.path("value")) {
                    int id = item.path("id").asInt();
                    if (found > 0) sb.append("\n---\n\n");
                    sb.append(formatWorkItem(id, item));
                    found++;
                }
            }
            if (found == 0) {
                log.info("get_work_items: no items returned for {}", workItemIds);
                return "No work items found for IDs: " + workItemIds;
            }
            log.info("get_work_items: returned {} of {} requested", found, requested);
            return sb.toString();
        } catch (Exception e) {
            log.error("get_work_items failed for {}", workItemIds, e);
            throw new RuntimeException(e.getMessage());
        }
    }

    private String formatWorkItem(int id, JsonNode item) {
        JsonNode fields = item.path("fields");
        String type = field(fields, "System.WorkItemType");
        String title = field(fields, "System.Title");

        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(type)
          .append(" #").append(id)
          .append(": ").append(title).append("\n\n");
        sb.append("**State:** ").append(field(fields, "System.State")).append("\n");
        sb.append("**Assigned To:** ").append(displayName(fields, "System.AssignedTo")).append("\n");
        sb.append("**Iteration:** ").append(field(fields, "System.IterationPath")).append("\n");
        sb.append("**Area:** ").append(field(fields, "System.AreaPath")).append("\n");

        String tags = field(fields, "System.Tags");
        if (!tags.isEmpty()) {
            sb.append("**Tags:** ").append(tags).append("\n");
        }

        String description = field(fields, "System.Description");
        if (!description.isEmpty()) {
            sb.append("\n## Description\n").append(description).append("\n");
        }

        String acceptance = field(fields, "Microsoft.VSTS.Common.AcceptanceCriteria");
        if (!acceptance.isEmpty()) {
            sb.append("\n## Acceptance Criteria\n").append(acceptance).append("\n");
        }

        JsonNode relations = item.path("relations");
        if (relations.isArray() && !relations.isEmpty()) {
            sb.append("\n## Relations\n");
            for (JsonNode rel : relations) {
                String relType = rel.path("attributes").path("name").asText(rel.path("rel").asText(""));
                String relUrl = rel.path("url").asText("");
                String relId = relUrl.contains("/") ? relUrl.substring(relUrl.lastIndexOf('/') + 1) : relUrl;
                sb.append("- **").append(relType).append(":** #").append(relId).append("\n");
            }
        }
        return sb.toString();
    }

    @McpTool(description = "Retrieve comments for an Azure DevOps (ADO) work item by its ID. Returns a list of comments with author, date, and text.")
    public String get_work_item_comments(@McpToolParam(description = "The numeric work item ID") int workItemId) {
        log.info("get_work_item_comments called for #{}", workItemId);
        try {
            JsonNode root = adoClient.getWorkItemComments(workItemId);
            JsonNode comments = root.path("comments");

            if (!comments.isArray() || comments.isEmpty()) {
                log.info("get_work_item_comments #{}: no comments found", workItemId);
                return "No comments found for work item #" + workItemId;
            }

            log.info("get_work_item_comments #{}: found {} comments", workItemId, comments.size());

            StringBuilder sb = new StringBuilder();
            sb.append("# Comments for Work Item #").append(workItemId).append("\n\n");

            for (JsonNode comment : comments) {
                String author = comment.path("createdBy").path("displayName").asText("Unknown");
                String date = comment.path("createdDate").asText("");
                String text = comment.path("text").asText("");

                sb.append("---\n");
                sb.append("**").append(author).append("** on ").append(date).append("\n\n");
                sb.append(text).append("\n\n");
            }

            return sb.toString();
        } catch (Exception e) {
            log.error("get_work_item_comments #{} failed", workItemId, e);
            return "Error retrieving comments for work item " + workItemId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "Add a comment to an Azure DevOps (ADO) work item. The text must be HTML.")
    public String add_comment(
            @McpToolParam(description = "The numeric work item ID") int workItemId,
            @McpToolParam(description = "The comment text (HTML)") String text) {
        log.info("add_comment called for #{}", workItemId);
        try {
            JsonNode result = adoClient.addWorkItemComment(workItemId, text);
            int commentId = result.path("id").asInt();
            String author = result.path("createdBy").path("displayName").asText("Unknown");
            String date = result.path("createdDate").asText("");
            log.info("add_comment #{}: comment #{} created by {}", workItemId, commentId, author);
            return "Comment #" + commentId + " added to work item #" + workItemId
                    + " by " + author + " on " + date;
        } catch (Exception e) {
            log.error("add_comment #{} failed", workItemId, e);
            return "Error adding comment to work item " + workItemId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "Get the current iteration (sprint) from Azure DevOps. Returns the iteration path and the start/finish date range it covers.")
    public String get_current_iteration() {
        log.info("get_current_iteration called");
        try {
            AdoClient.Iteration iteration = adoClient.getCurrentIteration();
            if (iteration.path().isEmpty()) {
                log.warn("get_current_iteration: no active sprint found");
                return "Error: No current iteration found. The team may not have an active sprint configured.";
            }
            log.info("get_current_iteration: {} ({} → {})",
                    iteration.path(), iteration.startDate(), iteration.finishDate());

            StringBuilder sb = new StringBuilder();
            sb.append("**Iteration:** ").append(iteration.path()).append("\n");
            sb.append("**Start:** ").append(formatIterationDate(iteration.startDate())).append("\n");
            sb.append("**End:** ").append(formatIterationDate(iteration.finishDate())).append("\n");
            return sb.toString();
        } catch (Exception e) {
            log.error("get_current_iteration failed", e);
            return "Error retrieving current iteration: " + e.getMessage();
        }
    }

    private static String formatIterationDate(String raw) {
        if (raw == null || raw.isEmpty()) return "(unset)";
        return raw.length() >= 10 ? raw.substring(0, 10) : raw;
    }

    @McpTool(description = "Create a new Azure DevOps (ADO) work item. " +
            "Iteration path defaults to the current sprint. " +
            "Area path defaults to the configured ADO_AREA_PATH. " +
            "A parent feature ID is required — ask the user for it before calling this tool. " +
            "Returns the ID and URL of the created item.")
    public String create_work_item(
            @McpToolParam(description = "The work item type, e.g. 'Task', 'Bug', 'User Story'") String type,
            @McpToolParam(description = "The title of the work item") String title,
            @McpToolParam(description = "The numeric ID of the parent Feature work item") int parentId,
            @McpToolParam(description = "The description (HTML supported). Pass empty string to omit.") String description,
            @McpToolParam(description = "The assigned person's display name. Pass empty string to leave unassigned.") String assignedTo,
            @McpToolParam(description = "The iteration path. Defaults to the current iteration if empty string is passed.") String iterationPath,
            @McpToolParam(description = "The area path. Defaults to the configured ADO_AREA_PATH if empty string is passed.") String areaPath
    ) {
        log.info("create_work_item called: type='{}', title='{}', parentId={}", type, title, parentId);
        try {
            // Optional string params may arrive null when omitted by the MCP client; required ones must be present.
            if (type == null || type.isBlank()) {
                return "Error: 'type' is required (e.g. 'Task', 'Bug', 'User Story').";
            }
            if (title == null || title.isBlank()) {
                return "Error: 'title' is required.";
            }
            description = description == null ? "" : description;
            assignedTo = assignedTo == null ? "" : assignedTo;
            iterationPath = iterationPath == null ? "" : iterationPath;
            areaPath = areaPath == null ? "" : areaPath;

            // Resolve iteration path default
            if (iterationPath.isEmpty()) {
                log.info("create_work_item: resolving current iteration");
                iterationPath = adoClient.getCurrentIteration().path();
                if (iterationPath.isEmpty()) {
                    log.warn("create_work_item: could not resolve current iteration");
                    return "Error: Could not determine the current iteration. Please provide the iteration path explicitly.";
                }
                log.info("create_work_item: resolved iteration to '{}'", iterationPath);
            }

            // Resolve area path default
            if (areaPath.isEmpty()) {
                areaPath = adoClient.getAreaPath();
                log.info("create_work_item: using default area path '{}'", areaPath);
            }

            ArrayNode patchOps = objectMapper.createArrayNode();
            addPatchOp(patchOps, "/fields/System.Title", title);
            addPatchOp(patchOps, "/fields/System.IterationPath", iterationPath);
            addPatchOp(patchOps, "/fields/System.AreaPath", areaPath);
            if (!description.isEmpty()) {
                addPatchOp(patchOps, "/fields/System.Description", description);
            }
            if (!assignedTo.isEmpty()) {
                addPatchOp(patchOps, "/fields/System.AssignedTo", assignedTo);
            }

            // Add parent link
            ObjectNode parentLink = objectMapper.createObjectNode();
            parentLink.put("op", "add");
            parentLink.put("path", "/relations/-");
            ObjectNode parentValue = objectMapper.createObjectNode();
            parentValue.put("rel", "System.LinkTypes.Hierarchy-Reverse");
            parentValue.put("url", adoClient.getWorkItemApiUrl(parentId));
            patchOps.add(parentLink.set("value", parentValue));

            JsonNode result = adoClient.createWorkItem(type, objectMapper.writeValueAsString(patchOps));

            int id = result.path("id").asInt();
            String url = result.path("_links").path("html").path("href").asText("");
            String state = result.path("fields").path("System.State").asText("");

            log.info("create_work_item: created {} #{} '{}' (state={}, parent=#{})", type, id, title, state, parentId);

            StringBuilder sb = new StringBuilder();
            sb.append("# Created ").append(type).append(" #").append(id).append("\n\n");
            sb.append("**Title:** ").append(title).append("\n");
            sb.append("**State:** ").append(state).append("\n");
            sb.append("**Iteration:** ").append(iterationPath).append("\n");
            sb.append("**Area:** ").append(areaPath).append("\n");
            sb.append("**Parent:** #").append(parentId).append("\n");
            if (!url.isEmpty()) {
                sb.append("**URL:** ").append(url).append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            log.error("create_work_item failed: type='{}', title='{}'", type, title, e);
            return "Error creating work item: " + e.getMessage();
        }
    }

    @McpTool(description = "Update the title of an existing Azure DevOps (ADO) work item (e.g. a User Story). " +
            "Returns the work item type, id and the new title.")
    public String update_work_item_title(
            @McpToolParam(description = "The numeric work item ID") int workItemId,
            @McpToolParam(description = "The new title") String title) {
        log.info("update_work_item_title called for #{}", workItemId);
        try {
            if (title == null || title.isBlank()) {
                return "Error: 'title' is required.";
            }
            ArrayNode patchOps = objectMapper.createArrayNode();
            ObjectNode op = objectMapper.createObjectNode();
            op.put("op", "replace");
            op.put("path", "/fields/System.Title");
            op.put("value", title);
            patchOps.add(op);

            JsonNode result = adoClient.updateWorkItem(workItemId, objectMapper.writeValueAsString(patchOps));
            JsonNode fields = result.path("fields");
            String type = field(fields, "System.WorkItemType");
            String newTitle = field(fields, "System.Title");
            log.info("update_work_item_title #{}: title set to '{}'", workItemId, newTitle);
            return "Updated " + (type.isEmpty() ? "work item" : type) + " #" + workItemId
                    + " title to: " + newTitle;
        } catch (Exception e) {
            log.error("update_work_item_title #{} failed", workItemId, e);
            return "Error updating work item " + workItemId + " title: " + e.getMessage();
        }
    }

    @McpTool(description = "Update the description and/or acceptance criteria of an existing Azure DevOps (ADO) work item. " +
            "Both fields accept HTML. Pass an empty string to leave a field unchanged.")
    public String update_work_item(
            @McpToolParam(description = "The numeric work item ID") int workItemId,
            @McpToolParam(description = "The new description (HTML). Pass empty string to leave unchanged.") String description,
            @McpToolParam(description = "The new acceptance criteria (HTML). Pass empty string to leave unchanged.") String acceptanceCriteria) {
        log.info("update_work_item called for #{}", workItemId);
        try {
            ArrayNode patchOps = objectMapper.createArrayNode();
            if (description != null && !description.isBlank()) {
                addPatchOp(patchOps, "/fields/System.Description", description);
            }
            if (acceptanceCriteria != null && !acceptanceCriteria.isBlank()) {
                addPatchOp(patchOps, "/fields/Microsoft.VSTS.Common.AcceptanceCriteria", acceptanceCriteria);
            }
            if (patchOps.isEmpty()) {
                return "Nothing to update: both description and acceptanceCriteria were empty.";
            }
            adoClient.updateWorkItem(workItemId, objectMapper.writeValueAsString(patchOps));
            log.info("update_work_item #{}: updated {} field(s)", workItemId, patchOps.size());
            return "Updated work item #" + workItemId + " ("
                    + (description != null && !description.isBlank() ? "description" : "")
                    + (description != null && !description.isBlank() && acceptanceCriteria != null && !acceptanceCriteria.isBlank() ? ", " : "")
                    + (acceptanceCriteria != null && !acceptanceCriteria.isBlank() ? "acceptance criteria" : "")
                    + ").";
        } catch (Exception e) {
            log.error("update_work_item #{} failed", workItemId, e);
            return "Error updating work item " + workItemId + ": " + e.getMessage();
        }
    }

    private static final Map<String, String> LINK_TYPES = Map.of(
            "related", "System.LinkTypes.Related",
            "parent", "System.LinkTypes.Hierarchy-Reverse",
            "child", "System.LinkTypes.Hierarchy-Forward",
            "predecessor", "System.LinkTypes.Dependency-Reverse",
            "successor", "System.LinkTypes.Dependency-Forward",
            "duplicate", "System.LinkTypes.Duplicate-Forward",
            "duplicate-of", "System.LinkTypes.Duplicate-Reverse");

    @McpTool(description = "Add a link from one Azure DevOps (ADO) work item to another. " +
            "Link types: related, parent, child, predecessor, successor, duplicate, duplicate-of. " +
            "The type describes the target relative to the source, e.g. type 'parent' with targetId=5 " +
            "makes #5 the parent of workItemId. Fails if the link already exists.")
    public String add_work_item_link(
            @McpToolParam(description = "The numeric ID of the work item to add the link to (source)") int workItemId,
            @McpToolParam(description = "The numeric ID of the work item to link to (target)") int targetId,
            @McpToolParam(description = "The link type: related, parent, child, predecessor, successor, duplicate or duplicate-of") String linkType,
            @McpToolParam(description = "Optional comment for the link. Pass empty string to omit.") String comment) {
        log.info("add_work_item_link called: #{} -> #{} ({})", workItemId, targetId, linkType);
        try {
            String rel = linkType == null ? null : LINK_TYPES.get(linkType.trim().toLowerCase());
            if (rel == null) {
                return "Error: unknown 'linkType' '" + linkType + "'. Valid values: "
                        + String.join(", ", new java.util.TreeSet<>(LINK_TYPES.keySet())) + ".";
            }
            if (workItemId == targetId) {
                return "Error: a work item cannot be linked to itself.";
            }

            ObjectNode value = objectMapper.createObjectNode();
            value.put("rel", rel);
            value.put("url", adoClient.getWorkItemApiUrl(targetId));
            if (comment != null && !comment.isBlank()) {
                ObjectNode attributes = objectMapper.createObjectNode();
                attributes.put("comment", comment);
                value.set("attributes", attributes);
            }
            ObjectNode op = objectMapper.createObjectNode();
            op.put("op", "add");
            op.put("path", "/relations/-");
            op.set("value", value);
            ArrayNode patchOps = objectMapper.createArrayNode();
            patchOps.add(op);

            adoClient.updateWorkItem(workItemId, objectMapper.writeValueAsString(patchOps));
            log.info("add_work_item_link: #{} -> #{} ({}) added", workItemId, targetId, rel);
            return "Added " + linkType.trim().toLowerCase() + " link: #" + workItemId + " -> #" + targetId + ".";
        } catch (Exception e) {
            log.error("add_work_item_link #{} -> #{} failed", workItemId, targetId, e);
            return "Error adding link from work item " + workItemId + " to " + targetId + ": " + e.getMessage();
        }
    }

    @McpTool(description = "List all Feature and Tech Feature work items under the configured ADO_AREA_PATH. " +
            "Returns ID, title, state, assigned-to, and iteration for each feature.")
    public String list_features() {
        log.info("list_features called");
        try {
            String wiql = "SELECT [System.Id] FROM WorkItems " +
                    "WHERE [System.WorkItemType] IN ('Feature', 'Tech Feature') " +
                    "AND [System.AreaPath] UNDER '" + wiqlLiteral(adoClient.getAreaPath()) + "' " +
                    "AND [System.State] <> 'Removed' " +
                    "ORDER BY [System.Id]";

            JsonNode wiqlResult = adoClient.queryWiql(wiql);
            JsonNode workItems = wiqlResult.path("workItems");

            if (!workItems.isArray() || workItems.isEmpty()) {
                log.info("list_features: no features found");
                return "No features found under area path " + adoClient.getAreaPath() + ".";
            }

            List<Integer> ids = new ArrayList<>();
            for (JsonNode item : workItems) {
                ids.add(item.path("id").asInt());
            }
            log.info("list_features: found {} features", ids.size());

            StringBuilder sb = new StringBuilder();
            sb.append("# Features — ").append(adoClient.getAreaPath()).append("\n\n");
            appendWorkItemLines(sb, ids, false);
            return sb.toString();
        } catch (Exception e) {
            log.error("list_features failed", e);
            return "Error listing features: " + e.getMessage();
        }
    }

    private static final int MAX_LIST_ITEMS = 200;

    @McpTool(description = "Run an arbitrary read-only WIQL (Work Item Query Language) query against Azure DevOps " +
            "and list the matching work items (type, id, title, state, assignee, iteration). Pass a flat " +
            "\"SELECT [System.Id] FROM WorkItems WHERE ... \" query; for tree / one-hop queries the target items " +
            "are listed. Useful field references: [System.AssignedTo] (use the @Me macro for the current user), " +
            "[System.State], [System.IterationPath], [System.WorkItemType], [System.AreaPath], [System.Tags]. " +
            "Only [System.Id] needs to be selected — full details are fetched separately. Results are capped at " +
            MAX_LIST_ITEMS + " items.")
    public String run_wiql_query(@McpToolParam(description = "The WIQL query string") String wiql) {
        log.info("run_wiql_query called: {}", wiql);
        try {
            if (wiql == null || wiql.isBlank()) {
                return "Error: 'wiql' is required.";
            }
            return runWiqlAndFormat("# WIQL query results", wiql,
                    "No work items matched the query.");
        } catch (Exception e) {
            log.error("run_wiql_query failed: {}", wiql, e);
            return "Error running WIQL query: " + e.getMessage();
        }
    }

    /** Fields whose change counts as real work on a ticket. Exact names on purpose: StackRank lives in Microsoft.VSTS.Common.*. */
    private static final Set<String> CHANGE_FIELDS = Set.of(
            "System.State", "System.AssignedTo", "System.Title", "System.Description", "System.History",
            "Microsoft.VSTS.Common.AcceptanceCriteria", "Microsoft.VSTS.TCM.ReproSteps",
            "Microsoft.VSTS.Common.Priority", "Microsoft.VSTS.Common.Severity",
            "Microsoft.VSTS.Scheduling.RemainingWork", "Microsoft.VSTS.Scheduling.CompletedWork",
            "Microsoft.VSTS.Scheduling.OriginalEstimate", "Microsoft.VSTS.Scheduling.StoryPoints",
            "Microsoft.VSTS.Scheduling.Effort", "Custom.Blockedbol");
    private static final int UPDATE_FETCH_THREADS = 6;
    private static final int MAX_INLINE_VALUE_LENGTH = 40;

    @McpTool(description = "List work items whose content or state YOU changed since a given day, ignoring noise such " +
            "as board re-ordering (StackRank), board column/lane moves and other system metadata. Candidates are " +
            "work items you ever edited that changed since the day; each one's update history is then inspected and " +
            "only your updates touching meaningful fields count: state, assignee, title, description, comments, " +
            "acceptance criteria, priority/severity, effort/scheduling, blocked flag and links. Iteration, area and tag " +
            "changes are always ignored; planning workload is reported from the meeting calendar. Results are grouped per day (server local time zone): under each day " +
            "every ticket (type, id, title, state) with a summary of what you changed on that day; a ticket's creation " +
            "is reported as 'created'. Also returns the ignored field names so the allowlist can be tuned.")
    public String my_changed_work_items(
            @McpToolParam(description = "First day to consider, YYYY-MM-DD (inclusive, server local time zone).") String since) {
        log.info("my_changed_work_items called: since='{}'", since);
        try {
            if (since == null || !DATE_PATTERN.matcher(since.trim()).matches()) {
                return "Error: 'since' must be in YYYY-MM-DD format.";
            }
            String day = since.trim();
            LocalDate sinceDay = LocalDate.parse(day);
            Instant sinceInstant = sinceDay.atStartOfDay(zone).toInstant();
            String myId = adoClient.getAuthenticatedUserId();
            // WIQL compares in UTC; start one day earlier so local midnight ahead of UTC cannot lose candidates.
            String wiql = "SELECT [System.Id] FROM WorkItems WHERE [System.TeamProject] = @Project"
                    + " AND EVER [System.ChangedBy] = @Me AND [System.ChangedDate] >= '" + sinceDay.minusDays(1) + "T00:00:00Z'"
                    + " AND [System.State] <> 'Removed' ORDER BY [System.ChangedDate] DESC";
            List<Integer> candidates = extractWiqlIds(adoClient.queryWiql(wiql));
            if (candidates.isEmpty()) {
                return "No work items changed since " + day + ".";
            }
            log.info("my_changed_work_items: {} candidates, inspecting updates", candidates.size());

            Map<Integer, Future<List<JsonNode>>> pending = new LinkedHashMap<>();
            ExecutorService pool = Executors.newFixedThreadPool(UPDATE_FETCH_THREADS);
            try {
                for (int id : candidates) {
                    pending.put(id, pool.submit(() -> adoClient.getWorkItemUpdates(id)));
                }
            } finally {
                pool.shutdown();
            }

            Set<String> ignored = new TreeSet<>();
            List<Integer> failed = new ArrayList<>();
            Map<Integer, Map<LocalDate, List<String>>> changed = new LinkedHashMap<>();
            for (Map.Entry<Integer, Future<List<JsonNode>>> entry : pending.entrySet()) {
                List<JsonNode> updates;
                try {
                    updates = entry.getValue().get();
                } catch (Exception e) {
                    log.warn("my_changed_work_items: could not fetch updates of #{}", entry.getKey(), e);
                    failed.add(entry.getKey());
                    continue;
                }
                Map<LocalDate, List<String>> perDay = summarizeMyChanges(updates, myId, sinceInstant, ignored, zone);
                if (!perDay.isEmpty()) {
                    changed.put(entry.getKey(), perDay);
                }
            }
            log.info("my_changed_work_items: {} of {} candidates have meaningful changes",
                    changed.size(), candidates.size());

            Map<LocalDate, Map<Integer, List<String>>> byDay = new TreeMap<>();
            changed.forEach((id, perDay) -> perDay.forEach((d, reasons) ->
                    byDay.computeIfAbsent(d, k -> new LinkedHashMap<>()).put(id, reasons)));

            Map<Integer, JsonNode> items = new HashMap<>();
            List<Integer> ids = new ArrayList<>(changed.keySet());
            int chunkSize = 200;
            for (int i = 0; i < ids.size(); i += chunkSize) {
                List<Integer> chunk = ids.subList(i, Math.min(i + chunkSize, ids.size()));
                for (JsonNode item : adoClient.getWorkItemsBatch(chunk).path("value")) {
                    items.put(item.path("id").asInt(), item);
                }
            }

            StringBuilder sb = new StringBuilder("# My changed work items since " + day
                    + " (" + changed.size() + " of " + candidates.size() + " candidates)\n"
                    + "_Days are in time zone " + zone + "._\n\n");
            for (Map.Entry<LocalDate, Map<Integer, List<String>>> dayEntry : byDay.entrySet()) {
                LocalDate d = dayEntry.getKey();
                sb.append("## ").append(d).append(" (")
                  .append(d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH)).append(")\n");
                for (Map.Entry<Integer, List<String>> ticket : dayEntry.getValue().entrySet()) {
                    int id = ticket.getKey();
                    JsonNode fields = items.containsKey(id) ? items.get(id).path("fields") : objectMapper.createObjectNode();
                    String type = field(fields, "System.WorkItemType");
                    sb.append("- ");
                    if (!type.isEmpty()) {
                        sb.append(type).append(" ");
                    }
                    sb.append("**#").append(id).append("** ").append(field(fields, "System.Title"))
                      .append(" [").append(field(fields, "System.State")).append("]: ")
                      .append(String.join("; ", ticket.getValue())).append("\n");
                }
                sb.append("\n");
            }
            if (changed.isEmpty()) {
                sb.append("None of the candidates has a meaningful change by you.\n");
            }
            if (!failed.isEmpty()) {
                sb.append("\n_Could not inspect: ").append(failed).append("_\n");
            }
            if (!ignored.isEmpty()) {
                sb.append("\n_Ignored fields: ").append(String.join(", ", ignored)).append("_\n");
            }
            return sb.toString();
        } catch (Exception e) {
            log.error("my_changed_work_items failed", e);
            return "Error retrieving changed work items: " + e.getMessage();
        }
    }

    /**
     * Describes the meaningful changes {@code myId} made in {@code updates} on or after {@code since}, per local day
     * in {@code zone}; unknown fields are collected into {@code ignored}. A ticket's first revision is reported as
     * just {@code created} (its initial field values are not individual changes).
     */
    private static Map<LocalDate, List<String>> summarizeMyChanges(List<JsonNode> updates, String myId, Instant since,
                                                                   Set<String> ignored, ZoneId zone) {
        Map<LocalDate, List<String>> perDay = new TreeMap<>();
        for (JsonNode update : updates) {
            if (!myId.equalsIgnoreCase(update.path("revisedBy").path("id").asText(""))) {
                continue;
            }
            Instant when = changedAt(update);
            if (when.isBefore(since)) {
                continue;
            }
            List<String> reasons = perDay.computeIfAbsent(when.atZone(zone).toLocalDate(), d -> new ArrayList<>());
            JsonNode state = update.path("fields").path("System.State");
            boolean created = update.path("rev").asInt() == 1
                    || (state.path("oldValue").asText("").isEmpty() && !state.path("newValue").asText("").isEmpty());
            if (created) {
                reasons.add("created");
                continue;
            }
            for (Map.Entry<String, JsonNode> change : update.path("fields").properties()) {
                String name = change.getKey();
                if (CHANGE_FIELDS.contains(name)) {
                    reasons.add(describeChange(name, change.getValue()));
                } else {
                    ignored.add(name);
                }
            }
            JsonNode relations = update.path("relations");
            if (relations.path("added").size() + relations.path("removed").size()
                    + relations.path("updated").size() > 0) {
                reasons.add("links changed");
            }
            if (update.hasNonNull("commentVersionRef")) {
                reasons.add("comment");
            }
        }
        perDay.values().removeIf(List::isEmpty);
        perDay.replaceAll((d, reasons) -> reasons.stream().distinct().toList());
        return perDay;
    }

    /** Real timestamp of an update: the latest revision reports revisedDate=9999-01-01, so prefer System.ChangedDate. */
    private static Instant changedAt(JsonNode update) {
        String raw = update.path("fields").path("System.ChangedDate").path("newValue").asText("");
        if (raw.isEmpty()) {
            raw = update.path("revisedDate").asText("");
        }
        try {
            return Instant.parse(raw);
        } catch (Exception e) {
            return Instant.now(); // unparsable timestamp: attribute to today rather than drop the change
        }
    }

    private static String describeChange(String field, JsonNode change) {
        if ("System.History".equals(field)) {
            return "comment";
        }
        String label = field.substring(field.lastIndexOf('.') + 1);
        String oldValue = changeValue(change.path("oldValue"));
        String newValue = changeValue(change.path("newValue"));
        if (oldValue.length() > MAX_INLINE_VALUE_LENGTH || newValue.length() > MAX_INLINE_VALUE_LENGTH) {
            return label + " edited";
        }
        return label + ": " + (oldValue.isEmpty() ? "(none)" : oldValue)
                + " → " + (newValue.isEmpty() ? "(none)" : newValue);
    }

    private static String changeValue(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return "";
        }
        return value.isObject() ? value.path("displayName").asText(value.toString()) : value.asText();
    }

    @McpTool(description = "List Azure DevOps work items assigned to you (the authenticated PAT user, resolved via " +
            "the @Me macro). Optionally filter by a single state (e.g. 'Active', 'New', 'Resolved', 'Closed') and/or " +
            "restrict to the current iteration. With no state filter, all states except 'Removed' are returned, " +
            "ordered by most recently changed. Returns type, id, title, state, assignee and iteration for each item.")
    public String my_work_items(
            @McpToolParam(required = false, description = "Filter to a single state, e.g. 'Active'. Empty/omitted returns all states except 'Removed'.") String state,
            @McpToolParam(required = false, description = "When true, only items in the current iteration are returned. Defaults to false.") Boolean currentIterationOnly) {
        boolean iterationOnly = currentIterationOnly != null && currentIterationOnly;
        log.info("my_work_items called: state='{}', currentIterationOnly={}", state, iterationOnly);
        try {
            StringBuilder wiql = new StringBuilder(
                    "SELECT [System.Id] FROM WorkItems WHERE [System.AssignedTo] = @Me");
            if (state != null && !state.isBlank()) {
                wiql.append(" AND [System.State] = '").append(wiqlLiteral(state.trim())).append("'");
            } else {
                wiql.append(" AND [System.State] <> 'Removed'");
            }
            String header = "# My work items";
            if (iterationOnly) {
                String iterationPath = adoClient.getCurrentIteration().path();
                if (iterationPath.isEmpty()) {
                    log.warn("my_work_items: could not resolve current iteration");
                    return "Error: Could not determine the current iteration. The team may not have an active sprint configured.";
                }
                wiql.append(" AND [System.IterationPath] = '").append(wiqlLiteral(iterationPath)).append("'");
                header += " — " + iterationPath;
            }
            wiql.append(" ORDER BY [System.ChangedDate] DESC");

            String emptyMessage = iterationOnly
                    ? "No work items assigned to you in the current iteration."
                    : "No work items assigned to you" + (state != null && !state.isBlank() ? " in state '" + state.trim() + "'." : ".");
            return runWiqlAndFormat(header, wiql.toString(), emptyMessage);
        } catch (Exception e) {
            log.error("my_work_items failed", e);
            return "Error retrieving your work items: " + e.getMessage();
        }
    }

    @McpTool(description = "List the contents of the current iteration (sprint) for the team's board — work items " +
            "under the configured ADO_AREA_PATH whose iteration is the current sprint. " +
            "Optionally filter by a single state (e.g. 'Active', 'New'). Returns type, id, title, state, assignee and " +
            "iteration for each item, ordered by type then id.")
    public String sprint_backlog(
            @McpToolParam(required = false, description = "Filter to a single state, e.g. 'Active'. Empty/omitted returns all states except 'Removed'.") String state) {
        log.info("sprint_backlog called: state='{}'", state);
        try {
            String iterationPath = adoClient.getCurrentIteration().path();
            if (iterationPath.isEmpty()) {
                log.warn("sprint_backlog: could not resolve current iteration");
                return "Error: Could not determine the current iteration. The team may not have an active sprint configured.";
            }
            StringBuilder wiql = new StringBuilder(
                    "SELECT [System.Id] FROM WorkItems WHERE [System.AreaPath] UNDER '"
                            + wiqlLiteral(adoClient.getAreaPath()) + "' AND [System.IterationPath] = '"
                            + wiqlLiteral(iterationPath) + "'");
            if (state != null && !state.isBlank()) {
                wiql.append(" AND [System.State] = '").append(wiqlLiteral(state.trim())).append("'");
            } else {
                wiql.append(" AND [System.State] <> 'Removed'");
            }
            wiql.append(" ORDER BY [System.WorkItemType], [System.Id]");

            return runWiqlAndFormat("# Sprint backlog — " + iterationPath, wiql.toString(),
                    "No work items in the current iteration (" + iterationPath + ").");
        } catch (Exception e) {
            log.error("sprint_backlog failed", e);
            return "Error retrieving sprint backlog: " + e.getMessage();
        }
    }

    /** Runs a flat (or tree) WIQL query, batch-fetches the matched items and renders them as a Markdown list. */
    private String runWiqlAndFormat(String header, String wiql, String emptyMessage) throws Exception {
        JsonNode wiqlResult = adoClient.queryWiql(wiql);
        List<Integer> ids = extractWiqlIds(wiqlResult);
        if (ids.isEmpty()) {
            log.info("WIQL query matched no items");
            return emptyMessage;
        }
        boolean truncated = ids.size() > MAX_LIST_ITEMS;
        List<Integer> shown = truncated ? ids.subList(0, MAX_LIST_ITEMS) : ids;
        log.info("WIQL query matched {} items{}", ids.size(), truncated ? " (truncated to " + MAX_LIST_ITEMS + ")" : "");

        StringBuilder sb = new StringBuilder();
        sb.append(header).append(" (").append(ids.size()).append(")\n\n");
        appendWorkItemLines(sb, shown, true);
        if (truncated) {
            sb.append("\n_Showing the first ").append(MAX_LIST_ITEMS)
              .append(" of ").append(ids.size()).append(" matching items._\n");
        }
        return sb.toString();
    }

    /** Pulls work item IDs out of a WIQL response, supporting both flat ({@code workItems}) and tree ({@code workItemRelations}) results. */
    private static List<Integer> extractWiqlIds(JsonNode wiqlResult) {
        List<Integer> ids = new ArrayList<>();
        JsonNode workItems = wiqlResult.path("workItems");
        if (workItems.isArray() && !workItems.isEmpty()) {
            for (JsonNode item : workItems) {
                ids.add(item.path("id").asInt());
            }
            return ids;
        }
        for (JsonNode rel : wiqlResult.path("workItemRelations")) {
            JsonNode target = rel.path("target");
            int id = target.path("id").asInt();
            if (id != 0 && !ids.contains(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** Batch-fetches {@code ids} and appends one Markdown bullet per item: optionally the type, then id, title, state, assignee, iteration. */
    private void appendWorkItemLines(StringBuilder sb, List<Integer> ids, boolean includeType) throws Exception {
        int chunkSize = 200;
        for (int i = 0; i < ids.size(); i += chunkSize) {
            List<Integer> chunk = ids.subList(i, Math.min(i + chunkSize, ids.size()));
            JsonNode batch = adoClient.getWorkItemsBatch(chunk);
            for (JsonNode item : batch.path("value")) {
                JsonNode fields = item.path("fields");
                int id = item.path("id").asInt();
                String title = field(fields, "System.Title");
                String stateValue = field(fields, "System.State");
                String assignedTo = displayName(fields, "System.AssignedTo");
                String iteration = field(fields, "System.IterationPath");
                sb.append("- ");
                if (includeType) {
                    String type = field(fields, "System.WorkItemType");
                    if (!type.isEmpty()) {
                        sb.append(type).append(" ");
                    }
                }
                sb.append("**#").append(id).append("** ").append(title)
                  .append(" [").append(stateValue).append("]");
                if (!"Unassigned".equals(assignedTo)) {
                    sb.append(" — ").append(assignedTo);
                }
                if (!iteration.isEmpty()) {
                    sb.append(" (").append(iteration).append(")");
                }
                sb.append("\n");
            }
        }
    }

    /** Escapes a value for safe inclusion inside a single-quoted WIQL string literal. */
    private static String wiqlLiteral(String value) {
        return value.replace("'", "''");
    }

    private static final double DAILY_CAP_HOURS = 7.0;
    private static final double UNREASONABLE_HOURS = 6.0;
    private static final double MINIMUM_UNREASONABLE_HOURS = 1.0;
    private static final int MINIMUM_MINUTES = 15;
    private static final java.util.regex.Pattern TICKET_NUMBER_PATTERN = java.util.regex.Pattern.compile("\\d{5,6}");
    private static final java.util.regex.Pattern DATE_PATTERN = java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    @McpTool(description = "Find the latest day you logged time in Time Log. " +
            "The tool checks the current ISO week first, then walks back week-by-week up to five previous weeks. " +
            "If no entries are found in that window, it returns an error.")
    public String get_last_logged_day() {
        log.info("get_last_logged_day called");
        try {
            TimeLogClient.LastLoggedDayResult result = timeLogClient.getLastLoggedDayInRecentWeeks();
            return "Last logged day: " + result.lastLoggedDay()
                    + " (week " + result.week() + ", " + result.entriesInWeek() + " entr"
                    + (result.entriesInWeek() == 1 ? "y" : "ies") + " found).";
        } catch (IllegalStateException e) {
            log.warn("get_last_logged_day: {}", e.getMessage());
            return "Error: " + e.getMessage();
        } catch (Exception e) {
            log.error("get_last_logged_day failed", e);
            return "Error retrieving last logged day: " + e.getMessage();
        }
    }

    @McpTool(description = "Report time logs on ADO tickets (Time Log) by reading a worklog YAML file. " +
            "The file may contain one or more records separated by '---' lines. Each record has " +
            "(one per line, 'key: value' format): topic, date (YYYY-MM-DD), ado_ticket (numeric ID or 'null'), " +
            "hours (decimal), description. Optionally: time_type (defaults to 'Implementation'). " +
            "Records with a valid ado_ticket are candidates for posting; ado_ticket must be 5–6 digits (numbers " +
            "only) — anything else is reported as an error and the entry is treated as unticketed. Records where " +
            "ado_ticket is missing or 'null' are returned grouped by date so they can be presented to the user. " +
            "DAILY CAP: each day's total work hours (ticketed + unticketed) is capped at 7h. When a day exceeds 7h, " +
            "'reasonable' entries (under 6h) are kept untouched; their hours are summed and subtracted from 7h, and " +
            "the remainder is split equally among the 'unreasonable' entries (6h or more), with each getting at " +
            "least 1h. Days at or under 7h are kept exactly as written. Minutes are rounded to the nearest minute; " +
            "a small entry keeps a 15-minute floor. " +
            "PARSE ERRORS: any record containing a line that is not 'key: value' is reported as an error and skipped " +
            "entirely — it is never posted. " +
            "DRY RUN IS THE DEFAULT: if dry_run is omitted or true, no API calls are made and the report instead " +
            "lists each ticketed entry with the exact fields (workItemId, date, hours, minutes, timeTypeDescription, " +
            "comment) so the user can mimic the call. Pass dry_run=false to actually post.")
    public String report_worklog_from_file(
            @McpToolParam(description = "Absolute path to the worklog file") String filePath,
            @McpToolParam(required = false, description = "Whether to skip the API calls and only describe what would be posted. Defaults to TRUE — pass false to actually post.") Boolean dryRun) {
        boolean isDryRun = dryRun == null || dryRun;
        log.info("report_worklog_from_file called: {} (dryRun={})", filePath, isDryRun);
        try {
            List<ParsedRecord> records = parseWorklogFile(filePath);
            if (records.isEmpty()) {
                return "No worklog entries found in " + filePath;
            }

            // ----- Pass 1: parse + validate, accumulate per-day raw totals -----
            List<ValidEntry> valid = new ArrayList<>();
            Map<String, Double> dailyRaw = new TreeMap<>();
            List<String> errors = new ArrayList<>();

            for (int i = 0; i < records.size(); i++) {
                ParsedRecord record = records.get(i);
                if (!record.malformedLines().isEmpty()) {
                    errors.add("Entry " + (i + 1) + ": could not parse line(s) (expected 'key: value'): "
                            + String.join(" | ", record.malformedLines())
                            + " — entry skipped, nothing posted for it");
                    continue;
                }
                Map<String, String> fields = record.fields();
                String ticketStr = fields.get("ado_ticket");
                String hoursStr = fields.get("hours");
                String date = fields.getOrDefault("date", "").trim();
                String description = firstNonBlank(fields.get("description"), fields.get("topic"));
                String topic = firstNonBlank(fields.get("topic"), fields.get("description"));
                if (topic.isEmpty()) topic = "(no topic)";
                String timeType = fields.getOrDefault("time_type", "").trim();
                if (timeType.isEmpty()) timeType = "Implementation";

                if (date.isEmpty()) {
                    errors.add("Entry " + (i + 1) + ": missing 'date'");
                    continue;
                }
                if (hoursStr == null || hoursStr.trim().isEmpty()) {
                    errors.add("Entry " + (i + 1) + " (" + date + "): missing 'hours'");
                    continue;
                }
                double rawHours;
                try {
                    rawHours = Double.parseDouble(hoursStr.trim());
                } catch (NumberFormatException e) {
                    errors.add("Entry " + (i + 1) + " (" + date + "): invalid 'hours' value '" + hoursStr + "'");
                    continue;
                }

                Integer ticketId = null;
                if (isTicketed(ticketStr)) {
                    String t = ticketStr.trim();
                    if (TICKET_NUMBER_PATTERN.matcher(t).matches()) {
                        ticketId = Integer.parseInt(t);
                    } else {
                        errors.add("Entry " + (i + 1) + " (" + date + "): ado_ticket '" + t
                                + "' is not a valid ticket (must be 5–6 digits); treated as unticketed");
                        // ticketId stays null — entry falls through to the unticketed bucket
                    }
                }

                valid.add(new ValidEntry(date, rawHours, ticketId, topic, description, timeType));
                dailyRaw.merge(date, rawHours, Double::sum);
            }

            // ----- For each over-cap day, keep reasonable entries (<6h) and split the leftover
            //       budget (7h - reasonable total) equally among the unreasonable entries (>=6h),
            //       each getting at least 1h. Days at/under 7h are left exactly as written. -----
            Set<String> cappedDays = new TreeSet<>();
            Map<String, Double> dailyReasonable = new HashMap<>();
            Map<String, Integer> dailyUnreasonableCount = new HashMap<>();
            for (Map.Entry<String, Double> e : dailyRaw.entrySet()) {
                if (e.getValue() > DAILY_CAP_HOURS) {
                    cappedDays.add(e.getKey());
                }
            }
            for (ValidEntry v : valid) {
                if (!cappedDays.contains(v.date)) continue;
                if (v.rawHours >= UNREASONABLE_HOURS) {
                    dailyUnreasonableCount.merge(v.date, 1, Integer::sum);
                } else {
                    dailyReasonable.merge(v.date, v.rawHours, Double::sum);
                }
            }

            // ----- Pass 2: compute each entry's posted minutes + dispatch -----
            List<String> postedLines = new ArrayList<>();
            List<TicketedEntry> wouldPost = new ArrayList<>();
            Map<String, List<UnticketedLine>> unticketedByDate = new TreeMap<>();

            for (ValidEntry v : valid) {
                boolean adjusted = false;
                double effectiveHours = v.rawHours;
                if (cappedDays.contains(v.date) && v.rawHours >= UNREASONABLE_HOURS) {
                    double leftover = DAILY_CAP_HOURS - dailyReasonable.getOrDefault(v.date, 0.0);
                    int count = dailyUnreasonableCount.get(v.date);
                    effectiveHours = Math.max(MINIMUM_UNREASONABLE_HOURS, leftover / count);
                    adjusted = true;
                }

                int minutes = (int) Math.round(effectiveHours * 60);
                if (minutes < MINIMUM_MINUTES) minutes = MINIMUM_MINUTES;

                if (v.ticketId != null) {
                    if (isDryRun) {
                        log.info("dry-run: would post ticket #{}, raw {}h → {}h → {} min, type='{}', date={}",
                                v.ticketId, v.rawHours, effectiveHours, minutes, v.timeType, v.date);
                        wouldPost.add(new TicketedEntry(v.ticketId, v.date, v.rawHours, minutes, v.timeType, v.description));
                    } else {
                        log.info("posting time log: ticket #{}, raw {}h → {}h → {} min, type='{}', date={}",
                                v.ticketId, v.rawHours, effectiveHours, minutes, v.timeType, v.date);
                        timeLogClient.addTimeLog(v.ticketId, v.date, minutes, v.timeType, v.description);
                        postedLines.add("#" + v.ticketId + " on " + v.date + ": " + minutes + " min ["
                                + v.timeType + "] — " + v.description + " (raw " + v.rawHours + "h"
                                + (adjusted ? ", reduced as unreasonable" : "") + ")");
                    }
                } else {
                    unticketedByDate.computeIfAbsent(v.date, k -> new ArrayList<>())
                            .add(new UnticketedLine(v.rawHours, minutes, v.topic));
                }
            }

            // ----- Build report -----
            StringBuilder result = new StringBuilder();
            result.append("# Worklog report");
            if (isDryRun) result.append(" (DRY RUN — no API calls made)");
            result.append("\n\n");

            if (!cappedDays.isEmpty()) {
                result.append("## Daily caps applied (").append(cappedDays.size()).append(")\n");
                for (String day : cappedDays) {
                    int unreasonable = dailyUnreasonableCount.getOrDefault(day, 0);
                    result.append("- ").append(day)
                            .append(": raw ").append(formatHours(dailyRaw.get(day))).append("h");
                    if (unreasonable == 0) {
                        result.append(" exceeds the ").append(formatHours(DAILY_CAP_HOURS))
                                .append("h cap, but all entries are reasonable (<")
                                .append(formatHours(UNREASONABLE_HOURS)).append("h) — nothing reduced\n");
                    } else {
                        double reasonableSum = dailyReasonable.getOrDefault(day, 0.0);
                        result.append(" → ").append(formatHours(reasonableSum)).append("h reasonable kept; ")
                                .append(unreasonable).append(unreasonable == 1 ? " entry " : " entries ")
                                .append("≥").append(formatHours(UNREASONABLE_HOURS))
                                .append("h share the remaining ")
                                .append(formatHours(DAILY_CAP_HOURS - reasonableSum)).append("h (≥1h each)\n");
                    }
                }
                result.append("\n");
            }

            if (isDryRun) {
                result.append("## Would post (").append(wouldPost.size()).append(")\n");
                if (wouldPost.isEmpty()) {
                    result.append("None.\n");
                } else {
                    for (TicketedEntry e : wouldPost) {
                        result.append("- workItemId: ").append(e.ticketId).append("\n")
                                .append("  date: ").append(e.date).append("\n")
                                .append("  hours: ").append(e.hours).append("\n")
                                .append("  minutes: ").append(e.minutes).append("\n")
                                .append("  timeTypeDescription: ").append(e.timeType).append("\n")
                                .append("  comment: ").append(e.comment).append("\n");
                    }
                }
            } else {
                result.append("## Posted (").append(postedLines.size()).append(")\n");
                if (postedLines.isEmpty()) {
                    result.append("None.\n");
                } else {
                    for (String line : postedLines) result.append("- ").append(line).append("\n");
                }
            }

            result.append("\n## Unticketed (grouped by day, not posted)\n");
            if (unticketedByDate.isEmpty()) {
                result.append("None.\n");
            } else {
                for (Map.Entry<String, List<UnticketedLine>> entry : unticketedByDate.entrySet()) {
                    String day = entry.getKey();
                    double dayTotal = dailyRaw.get(day);
                    boolean dayCapped = cappedDays.contains(day);
                    result.append("\n### ").append(day)
                            .append(" — ").append(formatHours(dayTotal)).append("h total");
                    if (dayCapped) {
                        result.append(" → over ").append(formatHours(DAILY_CAP_HOURS))
                                .append("h cap (entries ≥").append(formatHours(UNREASONABLE_HOURS))
                                .append("h reduced)");
                    }
                    result.append("\n");
                    for (UnticketedLine line : entry.getValue()) {
                        if (dayCapped) {
                            result.append("- ").append(line.rawHours).append("h → ").append(line.minutes)
                                    .append(" min: ").append(line.topic).append("\n");
                        } else {
                            result.append("- ").append(line.rawHours).append("h: ").append(line.topic).append("\n");
                        }
                    }
                }
            }

            if (!errors.isEmpty()) {
                result.append("\n## Errors (").append(errors.size()).append(")\n");
                for (String e : errors) result.append("- ").append(e).append("\n");
            }

            log.info("report_worklog_from_file: dryRun={}, ticketed={}, capped-days={}, unticketed-days={}, errors={}",
                    isDryRun, isDryRun ? wouldPost.size() : postedLines.size(),
                    cappedDays.size(), unticketedByDate.size(), errors.size());
            return result.toString();
        } catch (Exception e) {
            log.error("report_worklog_from_file failed: {}", filePath, e);
            return "Error reporting time log: " + e.getMessage();
        }
    }

    @McpTool(description = "Report a single time-log entry against one ADO ticket. " +
            "Parameterized single-entry counterpart to report_worklog_from_file — use it to log one ticket's " +
            "time directly without a file. Hours are converted to minutes (rounded to the nearest minute, with a " +
            "15-minute floor). No daily cap is applied: it posts exactly the one entry you specify. " +
            "DRY RUN IS THE DEFAULT: if dry_run is omitted or true, no API call is made and the tool only describes " +
            "what would be posted (workItemId, date, hours, minutes, timeTypeDescription, comment). Pass " +
            "dry_run=false to actually post.")
    public String report_worklog(
            @McpToolParam(description = "The numeric ADO work item / ticket ID to log time against") int workItemId,
            @McpToolParam(description = "The date of the work, YYYY-MM-DD") String date,
            @McpToolParam(description = "Hours worked (decimal, e.g. 1.5). Converted to minutes with a 15-minute floor.") double hours,
            @McpToolParam(description = "The work description / comment for the entry") String description,
            @McpToolParam(required = false, description = "Time type description; defaults to 'Implementation'.") String timeType,
            @McpToolParam(required = false, description = "Whether to skip the API call and only describe what would be posted. Defaults to TRUE — pass false to actually post.") Boolean dryRun) {
        boolean isDryRun = dryRun == null || dryRun;
        String type = (timeType == null || timeType.trim().isEmpty()) ? "Implementation" : timeType.trim();
        log.info("report_worklog called: ticket #{}, date={}, hours={}, type='{}' (dryRun={})",
                workItemId, date, hours, type, isDryRun);
        try {
            if (workItemId <= 0) {
                return "Error: workItemId must be a positive ticket number (got " + workItemId + ").";
            }
            String d = date == null ? "" : date.trim();
            if (!DATE_PATTERN.matcher(d).matches()) {
                return "Error: date must be in YYYY-MM-DD format (got '" + date + "').";
            }
            if (hours <= 0) {
                return "Error: hours must be greater than 0 (got " + hours + ").";
            }
            String comment = description == null ? "" : description.trim();
            if (comment.isEmpty()) {
                return "Error: description must not be empty.";
            }

            int minutes = (int) Math.round(hours * 60);
            if (minutes < MINIMUM_MINUTES) minutes = MINIMUM_MINUTES;

            if (isDryRun) {
                log.info("dry-run: would post ticket #{}, {}h → {} min, type='{}', date={}",
                        workItemId, hours, minutes, type, d);
                return "# Worklog entry (DRY RUN — no API call made)\n\n"
                        + "- workItemId: " + workItemId + "\n"
                        + "  date: " + d + "\n"
                        + "  hours: " + hours + "\n"
                        + "  minutes: " + minutes + "\n"
                        + "  timeTypeDescription: " + type + "\n"
                        + "  comment: " + comment + "\n"
                        + "\nPass dry_run=false to actually post this entry.";
            }

            log.info("posting time log: ticket #{}, {}h → {} min, type='{}', date={}",
                    workItemId, hours, minutes, type, d);
            timeLogClient.addTimeLog(workItemId, d, minutes, type, comment);
            log.info("report_worklog: posted #{} on {} ({} min)", workItemId, d, minutes);
            return "Posted time log: #" + workItemId + " on " + d + ": " + minutes + " min ["
                    + type + "] — " + comment + " (" + hours + "h)";
        } catch (Exception e) {
            log.error("report_worklog failed for #{}", workItemId, e);
            return "Error reporting time log for #" + workItemId + ": " + e.getMessage();
        }
    }

    private record ValidEntry(String date, double rawHours, Integer ticketId,
                              String topic, String description, String timeType) {}

    private record TicketedEntry(int ticketId, String date, double hours, int minutes,
                                 String timeType, String comment) {}

    private record UnticketedLine(double rawHours, int minutes, String topic) {}

    private static String formatHours(double h) {
        return Double.toString(Math.round(h * 100.0) / 100.0);
    }

    private static boolean isTicketed(String ticketStr) {
        if (ticketStr == null) return false;
        String t = ticketStr.trim();
        return !t.isEmpty() && !"null".equalsIgnoreCase(t);
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return "";
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    private record ParsedRecord(Map<String, String> fields, List<String> malformedLines) {
        boolean isEmpty() {
            return fields.isEmpty() && malformedLines.isEmpty();
        }
    }

    private List<ParsedRecord> parseWorklogFile(String filePath) throws Exception {
        List<ParsedRecord> records = new ArrayList<>();
        Map<String, String> current = new HashMap<>();
        List<String> malformed = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(filePath))) {
            String trimmed = line.trim();
            if (trimmed.equals("---")) {
                ParsedRecord record = new ParsedRecord(current, malformed);
                if (!record.isEmpty()) {
                    records.add(record);
                    current = new HashMap<>();
                    malformed = new ArrayList<>();
                }
                continue;
            }
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue; // blank lines and comments are not content
            }
            int colon = line.indexOf(':');
            if (colon > 0) {
                String key = line.substring(0, colon).trim();
                String value = line.substring(colon + 1).trim();
                current.put(key, value);
            } else {
                malformed.add(trimmed);
            }
        }
        ParsedRecord last = new ParsedRecord(current, malformed);
        if (!last.isEmpty()) {
            records.add(last);
        }
        return records;
    }

    private void addPatchOp(ArrayNode ops, String path, String value) {
        ObjectNode op = objectMapper.createObjectNode();
        op.put("op", "add");
        op.put("path", path);
        op.put("value", value);
        ops.add(op);
    }

    private static String field(JsonNode fields, String name) {
        JsonNode node = fields.path(name);
        if (node.isMissingNode() || node.isNull()) return "";
        return node.asText("");
    }

    private static String displayName(JsonNode fields, String name) {
        JsonNode node = fields.path(name);
        if (node.isMissingNode() || node.isNull()) return "Unassigned";
        if (node.isObject()) return node.path("displayName").asText("Unknown");
        return node.asText("Unknown");
    }
    private static final double DAILY_CAPACITY_HOURS = 7.0;
    @McpTool(description = "Export time logs for a specific ISO week (format: YYYY-Www, e.g., 2026-W40). " +
            "Returns work logged per day with daily totals, individual entries, and missing hours toward the 7-hour daily target. " +
            "Useful for reviewing your weekly progress and identifying any days that need additional logging.")
    public String export_worklogs_for_week(
            @McpToolParam(description = "ISO week in format YYYY-Www (e.g., 2026-W40)") String isoWeek) {
        log.info("export_worklogs_for_week called for week {}", isoWeek);
        try {
            List<TimeLogClient.DailyWorklogSummary> dailySummaries = timeLogClient.getWorklogsForWeek(isoWeek);
            if (dailySummaries.isEmpty()) {
                log.info("export_worklogs_for_week: no worklogs found for week {}", isoWeek);
                return "No worklogs found for week " + isoWeek + ".";
            }
            StringBuilder result = new StringBuilder();
            result.append("# Work Logs — Week ").append(isoWeek).append("\n\n");
            double weekTotal = 0.0;
            int daysLogged = 0;
            for (TimeLogClient.DailyWorklogSummary day : dailySummaries) {
                double logged = day.totalHours();
                double missing = DAILY_CAPACITY_HOURS - logged;
                weekTotal += logged;
                daysLogged++;
                result.append("## ").append(day.date()).append(" — ")
                        .append(formatHours(logged)).append("h")
                        .append(" (").append(day.totalMinutes()).append(" min)");
                if (missing > 0) {
                    result.append(" — **").append(formatHours(missing)).append("h missing**");
                } else if (missing < 0) {
                    result.append(" — **").append(formatHours(Math.abs(missing))).append("h over**");
                }
                result.append("\n\n");
                for (TimeLogClient.WorklogEntry entry : day.entries()) {
                    int hours = entry.minutes() / 60;
                    int minutes = entry.minutes() % 60;
                    String timeStr = hours > 0 ? hours + "h " + minutes + "m" : minutes + "m";
                    result.append("- ");
                    if (!entry.ticketId().isEmpty()) {
                        result.append("#").append(entry.ticketId()).append(" ");
                    }
                    result.append("[").append(entry.timeType()).append("] ")
                            .append(timeStr).append(": ")
                            .append(entry.description()).append("\n");
                }
                result.append("\n");
            }
            result.append("## Weekly Summary\n");
            result.append("- **Days logged:** ").append(daysLogged).append("\n");
            result.append("- **Total hours:** ").append(formatHours(weekTotal)).append("\n");
            result.append("- **Expected capacity:** ").append(formatHours(DAILY_CAPACITY_HOURS * daysLogged))
                    .append("h (").append(daysLogged).append(" days × 7h/day)\n");
            double weekMissing = (DAILY_CAPACITY_HOURS * daysLogged) - weekTotal;
            if (weekMissing > 0) {
                result.append("- **Missing:** ").append(formatHours(weekMissing)).append("h\n");
            } else if (weekMissing < 0) {
                result.append("- **Over capacity:** ").append(formatHours(Math.abs(weekMissing))).append("h\n");
            }
            log.info("export_worklogs_for_week: {} days logged, {:.1f}h total for week {}", daysLogged, weekTotal, isoWeek);
            return result.toString();
        } catch (Exception e) {
            log.error("export_worklogs_for_week failed for week {}", isoWeek, e);
            return "Error exporting worklogs for week " + isoWeek + ": " + e.getMessage();
        }
    }
    @McpTool(description = "Export time logs for a date range. " +
            "Queries worklogs from startDate to endDate (both inclusive, format: YYYY-MM-DD). " +
            "Returns work logged per day with daily totals, individual entries, and missing hours toward the 7-hour daily target. " +
            "Useful for ad-hoc time reviews across custom date ranges (e.g., a 2-week sprint or a specific period).")
    public String export_worklogs_for_date_range(
            @McpToolParam(description = "Start date in format YYYY-MM-DD (inclusive)") String startDateStr,
            @McpToolParam(description = "End date in format YYYY-MM-DD (inclusive)") String endDateStr) {
        log.info("export_worklogs_for_date_range called from {} to {}", startDateStr, endDateStr);
        try {
            java.time.LocalDate startDate = java.time.LocalDate.parse(startDateStr);
            java.time.LocalDate endDate = java.time.LocalDate.parse(endDateStr);
            if (startDate.isAfter(endDate)) {
                return "Error: startDate (" + startDateStr + ") must not be after endDate (" + endDateStr + ").";
            }
            List<TimeLogClient.DailyWorklogSummary> dailySummaries = timeLogClient.getWorklogsForDateRange(startDate, endDate);
            if (dailySummaries.isEmpty()) {
                log.info("export_worklogs_for_date_range: no worklogs found for {} to {}", startDateStr, endDateStr);
                return "No worklogs found for the date range " + startDateStr + " to " + endDateStr + ".";
            }
            StringBuilder result = new StringBuilder();
            result.append("# Work Logs — ").append(startDateStr).append(" to ").append(endDateStr).append("\n\n");
            double totalLogged = 0.0;
            int daysLogged = 0;
            int calendarDays = (int) java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1;
            for (TimeLogClient.DailyWorklogSummary day : dailySummaries) {
                double logged = day.totalHours();
                double missing = DAILY_CAPACITY_HOURS - logged;
                totalLogged += logged;
                daysLogged++;
                result.append("## ").append(day.date()).append(" — ")
                        .append(formatHours(logged)).append("h")
                        .append(" (").append(day.totalMinutes()).append(" min)");
                if (missing > 0) {
                    result.append(" — **").append(formatHours(missing)).append("h missing**");
                } else if (missing < 0) {
                    result.append(" — **").append(formatHours(Math.abs(missing))).append("h over**");
                }
                result.append("\n\n");
                for (TimeLogClient.WorklogEntry entry : day.entries()) {
                    int hours = entry.minutes() / 60;
                    int minutes = entry.minutes() % 60;
                    String timeStr = hours > 0 ? hours + "h " + minutes + "m" : minutes + "m";
                    result.append("- ");
                    if (!entry.ticketId().isEmpty()) {
                        result.append("#").append(entry.ticketId()).append(" ");
                    }
                    result.append("[").append(entry.timeType()).append("] ")
                            .append(timeStr).append(": ")
                            .append(entry.description()).append("\n");
                }
                result.append("\n");
            }
            int daysWithoutLogging = calendarDays - daysLogged;
            result.append("## Summary\n");
            result.append("- **Calendar days:** ").append(calendarDays).append("\n");
            result.append("- **Days logged:** ").append(daysLogged).append("\n");
            if (daysWithoutLogging > 0) {
                result.append("- **Days without logging:** ").append(daysWithoutLogging).append("\n");
            }
            result.append("- **Total hours logged:** ").append(formatHours(totalLogged)).append("\n");
            result.append("- **Expected capacity:** ").append(formatHours(DAILY_CAPACITY_HOURS * daysLogged))
                    .append("h (").append(daysLogged).append(" days × 7h/day)\n");
            double missing = (DAILY_CAPACITY_HOURS * daysLogged) - totalLogged;
            if (missing > 0) {
                result.append("- **Missing:** ").append(formatHours(missing)).append("h\n");
            } else if (missing < 0) {
                result.append("- **Over capacity:** ").append(formatHours(Math.abs(missing))).append("h\n");
            }
            log.info("export_worklogs_for_date_range: {} days logged ({} calendar days), {:.1f}h total from {} to {}", 
                    daysLogged, calendarDays, totalLogged, startDateStr, endDateStr);
            return result.toString();
        } catch (java.time.format.DateTimeParseException e) {
            log.error("export_worklogs_for_date_range: date format error", e);
            return "Error: dates must be in YYYY-MM-DD format (got '" + startDateStr + "' and '" + endDateStr + "').";
        } catch (Exception e) {
            log.error("export_worklogs_for_date_range failed", e);
            return "Error exporting worklogs: " + e.getMessage();
        }
    }
}
