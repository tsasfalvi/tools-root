package toolsroot.ado;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import toolsroot.ado.AdoClient;
import toolsroot.ado.AdoTools;
import toolsroot.ado.TimeLogClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdoToolsTest {

    @Mock
    AdoClient adoClient;
    @Mock
    TimeLogClient timeLogClient;

    private AdoTools adoTools;
    private final ObjectMapper mapper = new ObjectMapper();

    /** Mirror of AdoTools.MAX_LIST_ITEMS — kept in sync so truncation tests read clearly. */
    private static final int MAX_LIST_ITEMS_FOR_TEST = 200;

    @BeforeEach
    void setUp() {
        lenient().when(adoClient.getAreaPath()).thenReturn("Proj\\Team");
        adoTools = new AdoTools(adoClient, timeLogClient);
    }

    // -------------------------------------------------------------------------
    // get_work_item
    // -------------------------------------------------------------------------

    @Test
    void getWorkItem_returnsFormattedResult() throws Exception {
        when(adoClient.getWorkItem(123)).thenReturn(
                workItem(123, "User Story", "My Story", "Active", "John Doe",
                        "Proj\\Sprint 1", "Proj\\Platform", "Some description", null));

        String result = adoTools.get_work_item(123);

        assertThat(result)
                .contains("# User Story #123: My Story")
                .contains("**State:** Active")
                .contains("**Assigned To:** John Doe")
                .contains("**Iteration:** Proj\\Sprint 1")
                .contains("**Area:** Proj\\Platform")
                .contains("## Description")
                .contains("Some description")
                .doesNotContain("## Acceptance Criteria")
                .doesNotContain("**Tags:**");
    }

    @Test
    void getWorkItem_withTags_includesTagsLine() throws Exception {
        ObjectNode root = (ObjectNode) workItem(55, "Bug", "T", "Active", null,
                "i", "a", null, null);
        ((ObjectNode) root.get("fields")).put("System.Tags", "backend; urgent");

        when(adoClient.getWorkItem(55)).thenReturn(root);

        assertThat(adoTools.get_work_item(55)).contains("**Tags:** backend; urgent");
    }

    @Test
    void getWorkItem_withAcceptanceCriteria_includesBothSections() throws Exception {
        when(adoClient.getWorkItem(42)).thenReturn(
                workItem(42, "Task", "A task", "New", null,
                        "Proj\\Sprint 2", "Proj", null, "Must work"));

        String result = adoTools.get_work_item(42);

        assertThat(result)
                .contains("## Acceptance Criteria")
                .contains("Must work")
                .doesNotContain("## Description")
                .contains("**Assigned To:** Unassigned");
    }

    @Test
    void getWorkItem_withRelations_listsRelations() throws Exception {
        ObjectNode root = (ObjectNode) workItem(10, "Bug", "Bug title", "Active",
                null, "iter", "area", null, null);
        ArrayNode relations = mapper.createArrayNode();
        ObjectNode rel = mapper.createObjectNode();
        rel.put("rel", "System.LinkTypes.Hierarchy-Reverse");
        rel.put("url", "https://dev.azure.com/org/proj/_apis/wit/workitems/99");
        ObjectNode attrs = mapper.createObjectNode();
        attrs.put("name", "Parent");
        rel.set("attributes", attrs);
        relations.add(rel);
        root.set("relations", relations);

        when(adoClient.getWorkItem(10)).thenReturn(root);

        String result = adoTools.get_work_item(10);

        assertThat(result).contains("## Relations").contains("**Parent:** #99");
    }

    @Test
    void getWorkItem_onException_returnsErrorMessage() throws Exception {
        when(adoClient.getWorkItem(999)).thenThrow(new RuntimeException("Not found"));

        assertThat(adoTools.get_work_item(999)).startsWith("Error retrieving work item 999");
    }

    // -------------------------------------------------------------------------
    // get_work_items (batch)
    // -------------------------------------------------------------------------

    @Test
    void getWorkItems_returnsBlocksSeparatedByDivider() throws Exception {
        List<Integer> ids = List.of(10, 20);
        ObjectNode root = mapper.createObjectNode();
        ArrayNode value = mapper.createArrayNode();
        value.add(workItem(10, "User Story", "First", "Active", "Alice",
                "Proj\\Sprint 1", "Proj\\Platform", "Desc one", null));
        value.add(workItem(20, "Bug", "Second", "New", null,
                "Proj\\Sprint 1", "Proj\\Platform", null, "Must work"));
        root.set("value", value);
        when(adoClient.getWorkItemsBatchExpanded(ids)).thenReturn(root);

        String result = adoTools.get_work_items(ids);

        assertThat(result)
                .contains("# User Story #10: First")
                .contains("**Assigned To:** Alice")
                .contains("Desc one")
                .contains("\n---\n\n")
                .contains("# Bug #20: Second")
                .contains("**Assigned To:** Unassigned")
                .contains("## Acceptance Criteria")
                .contains("Must work");
    }

    @Test
    void getWorkItems_includesRelationsFromExpandedResponse() throws Exception {
        ObjectNode item = (ObjectNode) workItem(11, "Task", "T", "Active", null, "i", "a", null, null);
        ArrayNode relations = mapper.createArrayNode();
        ObjectNode rel = mapper.createObjectNode();
        rel.put("rel", "System.LinkTypes.Hierarchy-Reverse");
        rel.put("url", "https://dev.azure.com/org/proj/_apis/wit/workitems/77");
        ObjectNode attrs = mapper.createObjectNode();
        attrs.put("name", "Parent");
        rel.set("attributes", attrs);
        relations.add(rel);
        item.set("relations", relations);

        ObjectNode root = mapper.createObjectNode();
        ArrayNode value = mapper.createArrayNode();
        value.add(item);
        root.set("value", value);
        when(adoClient.getWorkItemsBatchExpanded(List.of(11))).thenReturn(root);

        String result = adoTools.get_work_items(List.of(11));

        assertThat(result).contains("## Relations").contains("**Parent:** #77");
    }

    @Test
    void getWorkItems_withTags_includesTagsLine() throws Exception {
        ObjectNode item = (ObjectNode) workItem(12, "Task", "T", "Active", null, "i", "a", null, null);
        ((ObjectNode) item.get("fields")).put("System.Tags", "frontend; review");

        ObjectNode root = mapper.createObjectNode();
        ArrayNode value = mapper.createArrayNode();
        value.add(item);
        root.set("value", value);
        when(adoClient.getWorkItemsBatchExpanded(List.of(12))).thenReturn(root);

        assertThat(adoTools.get_work_items(List.of(12))).contains("**Tags:** frontend; review");
    }

    @Test
    void getWorkItems_emptyList_throwsWithoutCallingClient() throws Exception {
        assertThatThrownBy(() -> adoTools.get_work_items(List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("workItemIds is empty.");
        verify(adoClient, never()).getWorkItemsBatchExpanded(any());
    }

    @Test
    void getWorkItems_noneReturned_reportsNoItemsFound() throws Exception {
        ObjectNode root = mapper.createObjectNode();
        root.set("value", mapper.createArrayNode());
        when(adoClient.getWorkItemsBatchExpanded(List.of(99999))).thenReturn(root);

        assertThat(adoTools.get_work_items(List.of(99999))).contains("No work items found for IDs: [99999]");
    }

    @Test
    void getWorkItems_onException_throwsWithOnlyMessage() throws Exception {
        when(adoClient.getWorkItemsBatchExpanded(any())).thenThrow(new RuntimeException("boom"));

        assertThatThrownBy(() -> adoTools.get_work_items(List.of(1, 2)))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("boom");
    }

    // -------------------------------------------------------------------------
    // get_work_item_comments
    // -------------------------------------------------------------------------

    @Test
    void getWorkItemComments_returnsFormattedComments() throws Exception {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode comments = mapper.createArrayNode();
        ObjectNode comment = mapper.createObjectNode();
        ObjectNode createdBy = mapper.createObjectNode();
        createdBy.put("displayName", "Alice");
        comment.set("createdBy", createdBy);
        comment.put("createdDate", "2024-01-01T10:00:00Z");
        comment.put("text", "Great work!");
        comments.add(comment);
        root.set("comments", comments);

        when(adoClient.getWorkItemComments(5)).thenReturn(root);

        String result = adoTools.get_work_item_comments(5);

        assertThat(result)
                .contains("# Comments for Work Item #5")
                .contains("**Alice**")
                .contains("Great work!");
    }

    @Test
    void getWorkItemComments_noComments_returnsEmptyMessage() throws Exception {
        ObjectNode root = mapper.createObjectNode();
        root.set("comments", mapper.createArrayNode());

        when(adoClient.getWorkItemComments(5)).thenReturn(root);

        assertThat(adoTools.get_work_item_comments(5)).contains("No comments found for work item #5");
    }

    @Test
    void getWorkItemComments_onException_returnsErrorMessage() throws Exception {
        when(adoClient.getWorkItemComments(5)).thenThrow(new RuntimeException("API error"));

        assertThat(adoTools.get_work_item_comments(5)).startsWith("Error retrieving comments for work item 5");
    }

    // -------------------------------------------------------------------------
    // add_comment
    // -------------------------------------------------------------------------

    @Test
    void addComment_returnsSuccessMessage() throws Exception {
        ObjectNode response = mapper.createObjectNode();
        response.put("id", 7);
        ObjectNode createdBy = mapper.createObjectNode();
        createdBy.put("displayName", "Bob");
        response.set("createdBy", createdBy);
        response.put("createdDate", "2024-02-01T12:00:00Z");

        when(adoClient.addWorkItemComment(20, "<p>Hello</p>")).thenReturn(response);

        String result = adoTools.add_comment(20, "<p>Hello</p>");

        assertThat(result).contains("Comment #7").contains("work item #20").contains("Bob");
    }

    @Test
    void addComment_onException_returnsErrorMessage() throws Exception {
        when(adoClient.addWorkItemComment(eq(20), anyString())).thenThrow(new RuntimeException("fail"));

        assertThat(adoTools.add_comment(20, "text")).startsWith("Error adding comment to work item 20");
    }

    // -------------------------------------------------------------------------
    // get_current_iteration
    // -------------------------------------------------------------------------

    @Test
    void getCurrentIteration_returnsPathAndDateRange() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration(
                "Proj\\Sprint 42", "2026-04-22T00:00:00Z", "2026-05-05T00:00:00Z"));

        assertThat(adoTools.get_current_iteration())
                .contains("**Iteration:** Proj\\Sprint 42")
                .contains("**Start:** 2026-04-22")
                .contains("**End:** 2026-05-05");
    }

    @Test
    void getCurrentIteration_missingDates_marksAsUnset() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration(
                "Proj\\Sprint 42", "", ""));

        assertThat(adoTools.get_current_iteration())
                .contains("**Iteration:** Proj\\Sprint 42")
                .contains("**Start:** (unset)")
                .contains("**End:** (unset)");
    }

    @Test
    void getCurrentIteration_noActiveSprint_returnsError() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("", "", ""));

        assertThat(adoTools.get_current_iteration()).startsWith("Error: No current iteration found");
    }

    @Test
    void getCurrentIteration_onException_returnsErrorMessage() throws Exception {
        when(adoClient.getCurrentIteration()).thenThrow(new RuntimeException("timeout"));

        assertThat(adoTools.get_current_iteration()).startsWith("Error retrieving current iteration");
    }

    // -------------------------------------------------------------------------
    // create_work_item
    // -------------------------------------------------------------------------

    @Test
    void createWorkItem_withExplicitPaths_createsAndReturnsDetails() throws Exception {
        when(adoClient.getWorkItemApiUrl(100)).thenReturn("https://dev.azure.com/.../100");
        when(adoClient.createWorkItem(eq("Task"), anyString()))
                .thenReturn(createResult(201, "New", "https://dev.azure.com/.../201"));

        String result = adoTools.create_work_item(
                "Task", "Do something", 100, "desc", "Alice", "Proj\\Sprint 1", "Proj\\Platform");

        assertThat(result)
                .contains("# Created Task #201")
                .contains("**Title:** Do something")
                .contains("**State:** New")
                .contains("**Iteration:** Proj\\Sprint 1")
                .contains("**Parent:** #100")
                .contains("https://dev.azure.com/.../201");
    }

    @Test
    void createWorkItem_emptyIteration_resolvesCurrentIteration() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("Proj\\Sprint 99", "", ""));
        when(adoClient.getWorkItemApiUrl(50)).thenReturn("https://dev.azure.com/.../50");
        when(adoClient.createWorkItem(eq("Bug"), anyString()))
                .thenReturn(createResult(300, "Active", ""));

        String result = adoTools.create_work_item("Bug", "A bug", 50, "", "", "", "Proj\\Custom");

        assertThat(result).contains("Proj\\Sprint 99");
        verify(adoClient).getCurrentIteration();
    }

    @Test
    void createWorkItem_emptyAreaPath_usesDefault() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("Proj\\Sprint 1", "", ""));
        when(adoClient.getWorkItemApiUrl(50)).thenReturn("https://dev.azure.com/.../50");
        when(adoClient.createWorkItem(eq("Task"), anyString()))
                .thenReturn(createResult(301, "New", ""));

        String result = adoTools.create_work_item("Task", "Title", 50, "", "", "", "");

        assertThat(result).contains("Proj\\Team");
    }

    @Test
    void createWorkItem_noCurrentIteration_returnsErrorWithoutCallingCreate() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("", "", ""));

        String result = adoTools.create_work_item("Task", "Title", 50, "", "", "", "area");

        assertThat(result).startsWith("Error: Could not determine the current iteration");
        verify(adoClient, never()).createWorkItem(any(), any());
    }

    @Test
    void createWorkItem_onException_returnsErrorMessage() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("Proj\\Sprint 1", "", ""));
        when(adoClient.getWorkItemApiUrl(anyInt())).thenReturn("url");
        when(adoClient.createWorkItem(anyString(), anyString())).thenThrow(new RuntimeException("fail"));

        assertThat(adoTools.create_work_item("Task", "Title", 1, "", "", "", "area"))
                .startsWith("Error creating work item");
    }

    // -------------------------------------------------------------------------
    // update_work_item_title
    // -------------------------------------------------------------------------

    @Test
    void updateWorkItemTitle_replacesTitleAndReturnsDetails() throws Exception {
        ObjectNode result = mapper.createObjectNode();
        result.put("id", 123);
        ObjectNode fields = mapper.createObjectNode();
        fields.put("System.WorkItemType", "User Story");
        fields.put("System.Title", "New title");
        result.set("fields", fields);
        when(adoClient.updateWorkItem(eq(123), anyString())).thenReturn(result);

        String out = adoTools.update_work_item_title(123, "New title");

        assertThat(out).isEqualTo("Updated User Story #123 title to: New title");
        verify(adoClient).updateWorkItem(eq(123), argThat(body ->
                body.contains("\"op\":\"replace\"")
                        && body.contains("/fields/System.Title")
                        && body.contains("New title")));
    }

    @Test
    void updateWorkItemTitle_blankTitle_returnsErrorWithoutCalling() throws Exception {
        assertThat(adoTools.update_work_item_title(123, "  ")).startsWith("Error: 'title' is required.");
        verify(adoClient, never()).updateWorkItem(anyInt(), anyString());
    }

    @Test
    void updateWorkItemTitle_onException_returnsErrorMessage() throws Exception {
        when(adoClient.updateWorkItem(eq(123), anyString())).thenThrow(new RuntimeException("conflict"));

        assertThat(adoTools.update_work_item_title(123, "x"))
                .startsWith("Error updating work item 123 title");
    }

    // -------------------------------------------------------------------------
    // add_work_item_link
    // -------------------------------------------------------------------------

    @Test
    void addWorkItemLink_related_patchesRelationWithTargetUrl() throws Exception {
        when(adoClient.getWorkItemApiUrl(456)).thenReturn("https://ado/_apis/wit/workItems/456");
        when(adoClient.updateWorkItem(eq(123), anyString())).thenReturn(mapper.createObjectNode());

        String out = adoTools.add_work_item_link(123, 456, "Related", "see also");

        assertThat(out).isEqualTo("Added related link: #123 -> #456.");
        verify(adoClient).updateWorkItem(eq(123), argThat(body ->
                body.contains("\"path\":\"/relations/-\"")
                        && body.contains("System.LinkTypes.Related")
                        && body.contains("https://ado/_apis/wit/workItems/456")
                        && body.contains("\"comment\":\"see also\"")));
    }

    @Test
    void addWorkItemLink_unknownType_returnsErrorWithoutCalling() throws Exception {
        assertThat(adoTools.add_work_item_link(1, 2, "bogus", "")).startsWith("Error: unknown 'linkType'");
        verify(adoClient, never()).updateWorkItem(anyInt(), anyString());
    }

    @Test
    void addWorkItemLink_selfLink_returnsError() throws Exception {
        assertThat(adoTools.add_work_item_link(1, 1, "related", "")).startsWith("Error: a work item cannot");
        verify(adoClient, never()).updateWorkItem(anyInt(), anyString());
    }

    @Test
    void addWorkItemLink_onException_returnsErrorMessage() throws Exception {
        when(adoClient.getWorkItemApiUrl(2)).thenReturn("u");
        when(adoClient.updateWorkItem(eq(1), anyString())).thenThrow(new RuntimeException("exists"));

        assertThat(adoTools.add_work_item_link(1, 2, "related", null))
                .startsWith("Error adding link from work item 1 to 2");
    }

    // -------------------------------------------------------------------------
    // list_features
    // -------------------------------------------------------------------------

    @Test
    void listFeatures_returnsFormattedList() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult(10, 20));
        when(adoClient.getWorkItemsBatch(anyList())).thenReturn(batchResult(
                new Object[]{10, "Feature One", "Active", "Alice", "Proj\\Sprint 1"},
                new Object[]{20, "Feature Two", "New",    null,    "Proj\\Sprint 2"}
        ));

        String result = adoTools.list_features();

        assertThat(result)
                .contains("# Features")
                .contains("**#10** Feature One [Active]")
                .contains("Alice")
                .contains("**#20** Feature Two [New]");
    }

    @Test
    void listFeatures_unassignedFeature_omitsAssignee() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult(5));
        when(adoClient.getWorkItemsBatch(List.of(5))).thenReturn(batchResult(
                new Object[]{5, "Solo Feature", "Active", null, "Proj\\Sprint 1"}
        ));

        String result = adoTools.list_features();

        assertThat(result).contains("**#5** Solo Feature [Active]").doesNotContain("Unassigned");
    }

    @Test
    void listFeatures_noFeatures_returnsEmptyMessage() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult());

        String result = adoTools.list_features();

        assertThat(result).contains("No features found");
        verify(adoClient, never()).getWorkItemsBatch(any());
    }

    @Test
    void listFeatures_queriesCorrectAreaPath() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult());

        adoTools.list_features();

        verify(adoClient).queryWiql(argThat(q ->
                q.contains("'Feature'") && q.contains("'Tech Feature'")
                        && q.contains("Proj\\Team")));
    }

    @Test
    void listFeatures_onException_returnsErrorMessage() throws Exception {
        when(adoClient.queryWiql(anyString())).thenThrow(new RuntimeException("timeout"));

        assertThat(adoTools.list_features()).startsWith("Error listing features");
    }

    // -------------------------------------------------------------------------
    // run_wiql_query
    // -------------------------------------------------------------------------

    @Test
    void runWiqlQuery_returnsFormattedListWithType() throws Exception {
        when(adoClient.queryWiql("SELECT [System.Id] FROM WorkItems")).thenReturn(wiqlResult(10, 20));
        when(adoClient.getWorkItemsBatch(List.of(10, 20))).thenReturn(batchResultTyped(
                new Object[]{10, "Task", "First", "Active", "Alice", "Proj\\Sprint 1"},
                new Object[]{20, "Bug", "Second", "New", null, "Proj\\Sprint 1"}
        ));

        String result = adoTools.run_wiql_query("SELECT [System.Id] FROM WorkItems");

        assertThat(result)
                .contains("# WIQL query results (2)")
                .contains("- Task **#10** First [Active] — Alice (Proj\\Sprint 1)")
                .contains("- Bug **#20** Second [New] (Proj\\Sprint 1)")
                .doesNotContain("Showing the first");
    }

    @Test
    void runWiqlQuery_blankWiql_returnsErrorWithoutQuerying() throws Exception {
        assertThat(adoTools.run_wiql_query("  ")).startsWith("Error: 'wiql' is required.");
        verify(adoClient, never()).queryWiql(anyString());
    }

    @Test
    void runWiqlQuery_noMatches_returnsEmptyMessage() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult());

        assertThat(adoTools.run_wiql_query("SELECT [System.Id] FROM WorkItems"))
                .isEqualTo("No work items matched the query.");
        verify(adoClient, never()).getWorkItemsBatch(any());
    }

    @Test
    void runWiqlQuery_treeResult_extractsTargetIds() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlTreeResult(31, 32));
        when(adoClient.getWorkItemsBatch(List.of(31, 32))).thenReturn(batchResultTyped(
                new Object[]{31, "User Story", "Parent", "Active", null, "i"},
                new Object[]{32, "Task", "Child", "New", null, "i"}
        ));

        String result = adoTools.run_wiql_query("SELECT [System.Id] FROM WorkItemLinks");

        assertThat(result)
                .contains("# WIQL query results (2)")
                .contains("User Story **#31** Parent")
                .contains("Task **#32** Child");
    }

    @Test
    void runWiqlQuery_aboveCap_truncatesAndNotes() throws Exception {
        int[] ids = new int[MAX_LIST_ITEMS_FOR_TEST + 1];
        for (int i = 0; i < ids.length; i++) ids[i] = i + 1;
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult(ids));
        // The batch content is irrelevant to the truncation note (driven by the matched id count).
        when(adoClient.getWorkItemsBatch(anyList())).thenReturn(batchResultTyped());

        String result = adoTools.run_wiql_query("SELECT [System.Id] FROM WorkItems");

        assertThat(result)
                .contains("# WIQL query results (" + (MAX_LIST_ITEMS_FOR_TEST + 1) + ")")
                .contains("Showing the first " + MAX_LIST_ITEMS_FOR_TEST
                        + " of " + (MAX_LIST_ITEMS_FOR_TEST + 1) + " matching items.");
    }

    @Test
    void runWiqlQuery_onException_returnsErrorMessage() throws Exception {
        when(adoClient.queryWiql(anyString())).thenThrow(new RuntimeException("bad query"));

        assertThat(adoTools.run_wiql_query("SELECT bad")).startsWith("Error running WIQL query");
    }

    // -------------------------------------------------------------------------
    // my_work_items
    // -------------------------------------------------------------------------

    @Test
    void myWorkItems_noState_usesMeMacroExcludesRemovedOrdersByChanged() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult(7));
        when(adoClient.getWorkItemsBatch(List.of(7))).thenReturn(batchResultTyped(
                new Object[]{7, "Task", "Mine", "Active", "Me", "Proj\\Sprint 1"}));

        String result = adoTools.my_work_items(null, null);

        assertThat(result).contains("# My work items (1)").contains("Task **#7** Mine [Active]");
        verify(adoClient).queryWiql(argThat(q ->
                q.contains("[System.AssignedTo] = @Me")
                        && q.contains("[System.State] <> 'Removed'")
                        && q.contains("ORDER BY [System.ChangedDate] DESC")
                        && !q.contains("[System.IterationPath]")));
        verify(adoClient, never()).getCurrentIteration();
    }

    @Test
    void myWorkItems_withState_filtersThatState() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult());

        String result = adoTools.my_work_items("Active", null);

        assertThat(result).isEqualTo("No work items assigned to you in state 'Active'.");
        verify(adoClient).queryWiql(argThat(q ->
                q.contains("[System.State] = 'Active'") && !q.contains("<> 'Removed'")));
    }

    @Test
    void myWorkItems_currentIterationOnly_addsIterationFilterAndHeader() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("Proj\\Sprint 42", "", ""));
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult(8));
        when(adoClient.getWorkItemsBatch(List.of(8))).thenReturn(batchResultTyped(
                new Object[]{8, "Bug", "Sprint bug", "Active", "Me", "Proj\\Sprint 42"}));

        String result = adoTools.my_work_items(null, true);

        assertThat(result).contains("# My work items — Proj\\Sprint 42 (1)");
        verify(adoClient).queryWiql(argThat(q ->
                q.contains("[System.AssignedTo] = @Me")
                        && q.contains("[System.IterationPath] = 'Proj\\Sprint 42'")));
    }

    @Test
    void myWorkItems_currentIterationOnly_noActiveSprint_returnsError() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("", "", ""));

        assertThat(adoTools.my_work_items(null, true))
                .startsWith("Error: Could not determine the current iteration");
        verify(adoClient, never()).queryWiql(anyString());
    }

    @Test
    void myWorkItems_noMatches_returnsEmptyMessage() throws Exception {
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult());

        assertThat(adoTools.my_work_items(null, null)).isEqualTo("No work items assigned to you.");
    }

    @Test
    void myWorkItems_onException_returnsErrorMessage() throws Exception {
        when(adoClient.queryWiql(anyString())).thenThrow(new RuntimeException("boom"));

        assertThat(adoTools.my_work_items(null, null)).startsWith("Error retrieving your work items");
    }

    // -------------------------------------------------------------------------
    // sprint_backlog
    // -------------------------------------------------------------------------

    @Test
    void sprintBacklog_buildsAreaAndIterationQuery() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("Proj\\Sprint 42", "", ""));
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult(1, 2));
        when(adoClient.getWorkItemsBatch(List.of(1, 2))).thenReturn(batchResultTyped(
                new Object[]{1, "User Story", "Story", "Active", "Alice", "Proj\\Sprint 42"},
                new Object[]{2, "Task", "Task", "New", "Bob", "Proj\\Sprint 42"}));

        String result = adoTools.sprint_backlog(null);

        assertThat(result)
                .contains("# Sprint backlog — Proj\\Sprint 42 (2)")
                .contains("User Story **#1** Story [Active] — Alice")
                .contains("Task **#2** Task [New] — Bob");
        verify(adoClient).queryWiql(argThat(q ->
                q.contains("[System.AreaPath] UNDER 'Proj\\Team'")
                        && q.contains("[System.IterationPath] = 'Proj\\Sprint 42'")
                        && q.contains("[System.State] <> 'Removed'")));
    }

    @Test
    void sprintBacklog_withState_filtersThatState() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("Proj\\Sprint 42", "", ""));
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult());

        adoTools.sprint_backlog("Active");

        verify(adoClient).queryWiql(argThat(q ->
                q.contains("[System.State] = 'Active'") && !q.contains("<> 'Removed'")));
    }

    @Test
    void sprintBacklog_noActiveSprint_returnsErrorWithoutQuerying() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("", "", ""));

        assertThat(adoTools.sprint_backlog(null))
                .startsWith("Error: Could not determine the current iteration");
        verify(adoClient, never()).queryWiql(anyString());
    }

    @Test
    void sprintBacklog_noMatches_returnsEmptyMessage() throws Exception {
        when(adoClient.getCurrentIteration()).thenReturn(new AdoClient.Iteration("Proj\\Sprint 42", "", ""));
        when(adoClient.queryWiql(anyString())).thenReturn(wiqlResult());

        assertThat(adoTools.sprint_backlog(null))
                .isEqualTo("No work items in the current iteration (Proj\\Sprint 42).");
    }

    @Test
    void sprintBacklog_onException_returnsErrorMessage() throws Exception {
        when(adoClient.getCurrentIteration()).thenThrow(new RuntimeException("timeout"));

        assertThat(adoTools.sprint_backlog(null)).startsWith("Error retrieving sprint backlog");
    }

    // -------------------------------------------------------------------------
    // get_last_logged_day
    // -------------------------------------------------------------------------

    @Test
    void getLastLoggedDay_returnsFormattedResponse() throws Exception {
        when(timeLogClient.getLastLoggedDayInRecentWeeks())
                .thenReturn(new TimeLogClient.LastLoggedDayResult(LocalDate.of(2026, 8, 12), "2026-W33", 3));

        String result = adoTools.get_last_logged_day();

        assertThat(result).isEqualTo("Last logged day: 2026-08-12 (week 2026-W33, 3 entries found).");
    }

    @Test
    void getLastLoggedDay_noEntriesInWindow_returnsErrorMessage() throws Exception {
        when(timeLogClient.getLastLoggedDayInRecentWeeks())
                .thenThrow(new IllegalStateException("No timelog result in the last 5 weeks."));

        String result = adoTools.get_last_logged_day();

        assertThat(result).isEqualTo("Error: No timelog result in the last 5 weeks.");
    }

    @Test
    void getLastLoggedDay_onClientFailure_returnsGenericError() throws Exception {
        when(timeLogClient.getLastLoggedDayInRecentWeeks())
                .thenThrow(new RuntimeException("HTTP 500"));

        String result = adoTools.get_last_logged_day();

        assertThat(result).isEqualTo("Error retrieving last logged day: HTTP 500");
    }

    // -------------------------------------------------------------------------
    // report_worklog_from_file
    // -------------------------------------------------------------------------

    @Test
    void reportWorklogFromFile_singleTicketedRecord(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.txt");
        Files.writeString(file,
                "topic: WIQL refactor\ndate: 2024-03-15\nado_ticket: 12345\nhours: 1.5\ndescription: Did work\n");

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        assertThat(result)
                .contains("## Posted (1)")
                .contains("#12345 on 2024-03-15: 90 min [Implementation] — Did work (raw 1.5h)")
                .contains("## Unticketed (grouped by day, not posted)\nNone.")
                .doesNotContain("Daily caps applied");
        verify(timeLogClient).addTimeLog(12345, "2024-03-15", 90, "Implementation", "Did work");
    }

    @Test
    void reportWorklogFromFile_customTimeType(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.txt");
        Files.writeString(file,
                "topic: Review\ndate: 2024-03-15\nado_ticket: 67890\nhours: 0.5\ndescription: Reviewed\ntime_type: Review\n");

        adoTools.report_worklog_from_file(file.toString(), false);

        verify(timeLogClient).addTimeLog(67890, "2024-03-15", 30, "Review", "Reviewed");
    }

    @Test
    void reportWorklogFromFile_unticketedRecord_groupedByDateNotPosted(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.txt");
        Files.writeString(file,
                "topic: brainstorming\ndate: 2024-03-15\nado_ticket: null\nhours: 1.0\ndescription: brainstorming\n");

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        assertThat(result)
                .contains("## Posted (0)")
                .contains("### 2024-03-15 — 1.0h total")
                .contains("- 1.0h: brainstorming");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklogFromFile_missingTicket_treatedAsUnticketed(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.txt");
        Files.writeString(file, "topic: orphan\ndate: 2024-03-15\nhours: 1.0\n");

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        assertThat(result)
                .contains("## Posted (0)")
                .contains("### 2024-03-15")
                .contains("- 1.0h: orphan");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklogFromFile_missingHours_recordedAsError(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.txt");
        Files.writeString(file, "ado_ticket: 12345\ndate: 2024-03-15\n");

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        assertThat(result)
                .contains("## Errors (1)")
                .contains("missing 'hours'");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklogFromFile_missingDate_recordedAsError(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.txt");
        Files.writeString(file, "ado_ticket: 12345\nhours: 1.0\n");

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        assertThat(result)
                .contains("## Errors (1)")
                .contains("missing 'date'");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklogFromFile_dryRunIsDefault_listsWhatWouldPostAndCallsNothing(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.yaml");
        Files.writeString(file, String.join("\n",
                "---",
                "topic: WIQL refactor",
                "date: 2024-03-15",
                "ado_ticket: 12345",
                "hours: 1.5",
                "description: Did work",
                "",
                "---",
                "topic: brainstorming",
                "date: 2024-03-15",
                "ado_ticket: null",
                "hours: 0.5",
                "description: brainstorming",
                ""));

        String result = adoTools.report_worklog_from_file(file.toString(), null);

        verifyNoInteractions(timeLogClient);
        assertThat(result)
                .contains("# Worklog report (DRY RUN — no API calls made)")
                .contains("## Would post (1)")
                .contains("- workItemId: 12345")
                .contains("  date: 2024-03-15")
                .contains("  hours: 1.5")
                .contains("  minutes: 90")
                .contains("  timeTypeDescription: Implementation")
                .contains("  comment: Did work")
                // unticketed grouping uses the day's full raw total (1.5h ticketed + 0.5h unticketed = 2.0h)
                .contains("### 2024-03-15 — 2.0h total")
                .contains("- 0.5h: brainstorming")
                .doesNotContain("Daily caps applied");
    }

    @Test
    void reportWorklogFromFile_dryRunExplicitlyTrue_sameAsDefault(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.txt");
        Files.writeString(file,
                "topic: t\ndate: 2024-03-15\nado_ticket: 12345\nhours: 1.0\ndescription: d\n");

        String result = adoTools.report_worklog_from_file(file.toString(), true);

        verifyNoInteractions(timeLogClient);
        assertThat(result)
                .contains("DRY RUN")
                .contains("## Would post (1)")
                .contains("- workItemId: 12345");
    }

    @Test
    void reportWorklogFromFile_multipleRecords_postsTicketedAndGroupsRest(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("worklog.yaml");
        Files.writeString(file, String.join("\n",
                "---",
                "topic: kafka spike",
                "date: 2024-03-15",
                "ado_ticket: null",
                "hours: 2.0",
                "description: kafka spike",
                "",
                "---",
                "topic: review",
                "date: 2024-03-15",
                "ado_ticket: 10100",
                "hours: 0.5",
                "description: review",
                "",
                "---",
                "topic: meeting",
                "date: 2024-03-16",
                "ado_ticket: null",
                "hours: 1.0",
                "description: meeting",
                ""));

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        verify(timeLogClient).addTimeLog(10100, "2024-03-15", 30, "Implementation", "review");
        verify(timeLogClient, times(1)).addTimeLog(anyInt(), anyString(), anyInt(), anyString(), anyString());

        assertThat(result)
                .contains("## Posted (1)")
                .contains("#10100 on 2024-03-15: 30 min [Implementation] — review (raw 0.5h)")
                // 2024-03-15 day total = 2.0 (kafka) + 0.5 (review) = 2.5h, no cap (< 7h)
                .contains("### 2024-03-15 — 2.5h total")
                .contains("- 2.0h: kafka spike")
                .contains("### 2024-03-16 — 1.0h total")
                .contains("- 1.0h: meeting")
                .doesNotContain("Daily caps applied");
    }

    @Test
    void reportWorklogFromFile_dailyCapReducesOnlyUnreasonableEntries(@TempDir Path tempDir) throws Exception {
        // Day 2024-05-01: total = 6 + 3 + 0.875 + 0.125 = 10.0h → exceeds the 7h cap.
        // Reasonable entries (<6h) are kept untouched; the remainder of the 7h budget is split
        // equally among the unreasonable entries (>=6h), each getting at least 1h:
        //   reasonable kept: chunk 3.0h, ticket 10002 0.875h, ticket 10003 0.125h → sum 4.0h
        //   leftover = 7 - 4.0 = 3.0h, split among 1 unreasonable entry (ticket 10001 6.0h) → 3.0h
        //   ticket 10001:  6.0h ≥6h → reduced to 3.0h    → round(3.0 × 60) = 180 min
        //   unticketed:    3.0h kept                      → round(3.0 × 60) = 180 min
        //   ticket 10002:  0.875h kept                    → round(0.875 × 60) = 53 min
        //   ticket 10003:  0.125h kept → 8 min → 15 min floor
        // Day 2024-05-02: total 0.4h → uncapped. minutes = round(0.4 * 60) = 24 (NOT snapped to 15).
        Path file = tempDir.resolve("worklog.yaml");
        Files.writeString(file, String.join("\n",
                "---",
                "topic: big",
                "date: 2024-05-01",
                "ado_ticket: 10001",
                "hours: 6.0",
                "description: big",
                "",
                "---",
                "topic: chunk",
                "date: 2024-05-01",
                "ado_ticket: null",
                "hours: 3.0",
                "description: chunk",
                "",
                "---",
                "topic: small",
                "date: 2024-05-01",
                "ado_ticket: 10002",
                "hours: 0.875",
                "description: small",
                "",
                "---",
                "topic: tiny",
                "date: 2024-05-01",
                "ado_ticket: 10003",
                "hours: 0.125",
                "description: tiny",
                "",
                "---",
                "topic: short",
                "date: 2024-05-02",
                "ado_ticket: 10004",
                "hours: 0.4",
                "description: short",
                ""));

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        verify(timeLogClient).addTimeLog(10001, "2024-05-01", 180, "Implementation", "big");   // reduced 6.0h → 3.0h
        verify(timeLogClient).addTimeLog(10002, "2024-05-01", 53,  "Implementation", "small"); // reasonable, kept
        verify(timeLogClient).addTimeLog(10003, "2024-05-01", 15,  "Implementation", "tiny");  // reasonable, 15-min floor
        verify(timeLogClient).addTimeLog(10004, "2024-05-02", 24,  "Implementation", "short"); // uncapped day
        verify(timeLogClient, times(4)).addTimeLog(anyInt(), anyString(), anyInt(), anyString(), anyString());

        assertThat(result)
                .contains("## Daily caps applied (1)")
                .contains("- 2024-05-01: raw 10.0h → 4.0h reasonable kept; 1 entry ≥6.0h share the remaining 3.0h (≥1h each)")
                .contains("## Posted (4)")
                .contains("#10001 on 2024-05-01: 180 min [Implementation] — big (raw 6.0h, reduced as unreasonable)")
                .contains("#10002 on 2024-05-01: 53 min")
                .contains("#10003 on 2024-05-01: 15 min [Implementation] — tiny (raw 0.125h)")
                .contains("#10004 on 2024-05-02: 24 min [Implementation] — short (raw 0.4h)")
                .contains("### 2024-05-01 — 10.0h total → over 7.0h cap (entries ≥6.0h reduced)")
                .contains("- 3.0h → 180 min: chunk");  // reasonable unticketed entry kept
        assertThat(result).doesNotContain("Dropped").doesNotContain("Skipped");
    }

    @Test
    void reportWorklogFromFile_invalidTicketNumber_reportedAsErrorAndUnticketed(@TempDir Path tempDir) throws Exception {
        // 2808 is in the real worklog file but has only 4 digits — flag and treat as unticketed.
        // Cover all three rejection cases: too short, too long, non-digit.
        Path file = tempDir.resolve("worklog.yaml");
        Files.writeString(file, String.join("\n",
                "---",
                "topic: short",
                "date: 2024-06-01",
                "ado_ticket: 2808",
                "hours: 1.0",
                "description: short ticket case",
                "",
                "---",
                "topic: long",
                "date: 2024-06-01",
                "ado_ticket: 1234567",
                "hours: 1.0",
                "description: long ticket case",
                "",
                "---",
                "topic: letters",
                "date: 2024-06-01",
                "ado_ticket: ABC123",
                "hours: 1.0",
                "description: letters case",
                "",
                "---",
                "topic: valid",
                "date: 2024-06-01",
                "ado_ticket: 12345",
                "hours: 1.0",
                "description: valid case",
                ""));

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        verify(timeLogClient).addTimeLog(12345, "2024-06-01", 60, "Implementation", "valid case");
        verify(timeLogClient, times(1)).addTimeLog(anyInt(), anyString(), anyInt(), anyString(), anyString());

        assertThat(result)
                .contains("## Errors (3)")
                .contains("ado_ticket '2808' is not a valid ticket (must be 5–6 digits); treated as unticketed")
                .contains("ado_ticket '1234567' is not a valid ticket (must be 5–6 digits); treated as unticketed")
                .contains("ado_ticket 'ABC123' is not a valid ticket (must be 5–6 digits); treated as unticketed")
                // The 3 rejected entries fall through to the unticketed bucket so the user can see them
                // (the unticketed bucket displays the topic, not the description)
                .contains("- 1.0h: short")
                .contains("- 1.0h: long")
                .contains("- 1.0h: letters")
                // 06-01 raw = 4.0h (4 × 1.0h, all entries count toward the day total), under cap
                .contains("### 2024-06-01 — 4.0h total");
    }

    @Test
    void reportWorklogFromFile_fileNotFound_returnsError() {
        assertThat(adoTools.report_worklog_from_file("/nonexistent/path/file.txt", false))
                .startsWith("Error reporting time log");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklogFromFile_worklogFixture_keepsReasonableReducesUnreasonable() throws Exception {
        URL resource = getClass().getClassLoader().getResource("worklog.yaml");
        assertThat(resource).as("worklog YAML test resource").isNotNull();
        Path file = Path.of(resource.toURI());

        String result = adoTools.report_worklog_from_file(file.toString(), false);

        // All 19 valid ticketed entries post (nothing is dropped). On over-cap days the reasonable
        // (<6h) entries keep their hours, and unreasonable (>=6h) entries are reduced to an equal
        // share of the leftover budget (>=1h each → 60 min). #1234 (4 digits) is reported as an error.
        verify(timeLogClient).addTimeLog(200001, "2026-04-13", 15,  "Implementation", "Work on 200001");
        verify(timeLogClient).addTimeLog(200002, "2026-04-14", 60,  "Implementation", "Work on 200002"); // unreasonable → 1h
        verify(timeLogClient).addTimeLog(200003, "2026-04-14", 60,  "Implementation", "Work on 200003");          // unreasonable → 1h
        verify(timeLogClient).addTimeLog(200004,  "2026-04-15", 197, "Implementation", "Work on 200004"); // reasonable kept
        verify(timeLogClient).addTimeLog(200005,  "2026-04-17", 23,  "Implementation", "Work on 200005");
        verify(timeLogClient).addTimeLog(200006, "2026-04-17", 66,  "Implementation", "Work on 200006");
        verify(timeLogClient).addTimeLog(200007, "2026-04-17", 153, "Implementation", "Work on 200007");
        verify(timeLogClient).addTimeLog(200008, "2026-04-17", 60,  "Implementation", "Work on 200008"); // unreasonable → 1h
        verify(timeLogClient).addTimeLog(200009, "2026-04-17", 15,  "Implementation", "Work on 200009");
        verify(timeLogClient).addTimeLog(200006, "2026-04-17", 15,  "Implementation", "Follow-up on 200006");
        verify(timeLogClient).addTimeLog(200009, "2026-04-17", 23,  "Implementation", "Follow-up on 200009");
        verify(timeLogClient).addTimeLog(200005,  "2026-04-20", 420, "Implementation", "Follow-up on 200005"); // sole entry → full 7h
        verify(timeLogClient).addTimeLog(200010,  "2026-04-21", 271, "Implementation", "Work on 200010");
        verify(timeLogClient).addTimeLog(200002, "2026-04-21", 44,  "Implementation", "Follow-up on 200002");
        verify(timeLogClient).addTimeLog(200011,  "2026-04-22", 15,  "Implementation", "");
        verify(timeLogClient).addTimeLog(200012, "2026-04-27", 328, "Implementation", "Work on 200012"); // reasonable kept
        verify(timeLogClient).addTimeLog(200013,  "2026-04-29", 199, "Implementation", "Work on 200013"); // reasonable kept
        verify(timeLogClient).addTimeLog(200014,  "2026-04-29", 60,  "Implementation", "Work on 200014");  // unreasonable → 1h
        verify(timeLogClient).addTimeLog(200015, "2026-04-29", 60,  "Implementation", "Work on 200015");        // unreasonable → 1h
        verify(timeLogClient, times(19)).addTimeLog(anyInt(), anyString(), anyInt(), anyString(), anyString());

        assertThat(result)
                .contains("# Worklog report")
                .contains("## Daily caps applied (12)")
                // a day over 7h whose entries are all reasonable is flagged but nothing is reduced
                .contains("- 2026-04-13: raw 9.77h exceeds the 7.0h cap, but all entries are reasonable (<6.0h) — nothing reduced")
                // a day with unreasonable entries shows the reasonable/leftover split
                .contains("- 2026-04-14: raw 770.5h → 6.71h reasonable kept; 4 entries ≥6.0h share the remaining 0.29h (≥1h each)")
                .contains("## Posted (19)")
                .contains("#200001 on 2026-04-13: 15 min [Implementation] — Work on 200001 (raw 0.25h)")
                .contains("#200005 on 2026-04-20: 420 min [Implementation]")
                .contains("## Errors (1)")
                .contains("ado_ticket '1234' is not a valid ticket (must be 5–6 digits); treated as unticketed")
                .contains("## Unticketed (grouped by day, not posted)")
                .contains("### 2026-04-06 — 0.25h total")     // uncapped day, no cap note appended
                .contains("Unticketed note one")
                .contains("### 2026-04-13 — 9.77h total → over 7.0h cap (entries ≥6.0h reduced)")
                .contains("Invalid ticket note")
                .contains("### 2026-04-30 — 3.77h total");
        assertThat(result)
                .doesNotContain("### 2026-04-30 — 3.77h total → over")
                .doesNotContain("Dropped")
                .doesNotContain("Skipped")
                .doesNotContain("#1234 on");
    }

    @Test
    void reportWorklogFromFile_worklogFixture_dryRunDefault_listsAllAndCallsNothing() throws Exception {
        URL resource = getClass().getClassLoader().getResource("worklog.yaml");
        assertThat(resource).as("worklog YAML test resource").isNotNull();
        Path file = Path.of(resource.toURI());

        String result = adoTools.report_worklog_from_file(file.toString(), null);

        verifyNoInteractions(timeLogClient);
        assertThat(result)
                .contains("# Worklog report (DRY RUN — no API calls made)")
                .contains("## Daily caps applied (12)")
                // all 19 valid ticketed entries would post (nothing is dropped)
                .contains("## Would post (19)")
                // mimic block (raw hours + post-cap minutes) for first ticketed entry
                .contains("- workItemId: 200001")
                .contains("  date: 2026-04-13")
                .contains("  hours: 0.25")
                .contains("  minutes: 15")
                .contains("  timeTypeDescription: Implementation")
                .contains("  comment: Work on 200001")
                .contains("## Unticketed (grouped by day, not posted)")
                .contains("### 2026-04-06");
        assertThat(result).doesNotContain("Dropped").doesNotContain("Skipped");
    }

    // -------------------------------------------------------------------------
    // report_worklog (single entry)
    // -------------------------------------------------------------------------

    @Test
    void reportWorklog_dryRunIsDefault_describesAndCallsNothing() throws Exception {
        String result = adoTools.report_worklog(12345, "2024-03-15", 1.5, "Did work", null, null);

        assertThat(result)
                .contains("DRY RUN")
                .contains("workItemId: 12345")
                .contains("date: 2024-03-15")
                .contains("minutes: 90")
                .contains("timeTypeDescription: Implementation")
                .contains("comment: Did work");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklog_dryRunFalse_postsEntry() throws Exception {
        String result = adoTools.report_worklog(12345, "2024-03-15", 1.5, "Did work", null, false);

        verify(timeLogClient).addTimeLog(12345, "2024-03-15", 90, "Implementation", "Did work");
        assertThat(result).contains("Posted time log: #12345 on 2024-03-15: 90 min [Implementation] — Did work");
    }

    @Test
    void reportWorklog_customTimeType() throws Exception {
        adoTools.report_worklog(67890, "2024-03-15", 0.5, "Reviewed", "Review", false);

        verify(timeLogClient).addTimeLog(67890, "2024-03-15", 30, "Review", "Reviewed");
    }

    @Test
    void reportWorklog_belowFifteenMinutes_flooredToFifteen() throws Exception {
        adoTools.report_worklog(12345, "2024-03-15", 0.1, "quick", null, false);

        verify(timeLogClient).addTimeLog(12345, "2024-03-15", 15, "Implementation", "quick");
    }

    @Test
    void reportWorklog_invalidDate_returnsErrorAndPostsNothing() throws Exception {
        String result = adoTools.report_worklog(12345, "15-03-2024", 1.0, "work", null, false);

        assertThat(result).contains("date must be in YYYY-MM-DD format");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklog_nonPositiveHours_returnsErrorAndPostsNothing() throws Exception {
        String result = adoTools.report_worklog(12345, "2024-03-15", 0.0, "work", null, false);

        assertThat(result).contains("hours must be greater than 0");
        verifyNoInteractions(timeLogClient);
    }

    @Test
    void reportWorklog_blankDescription_returnsErrorAndPostsNothing() throws Exception {
        String result = adoTools.report_worklog(12345, "2024-03-15", 1.0, "   ", null, false);

        assertThat(result).contains("description must not be empty");
        verifyNoInteractions(timeLogClient);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private JsonNode workItem(int id, String type, String title, String state,
                              String assignedTo, String iteration, String area,
                              String description, String acceptance) {
        ObjectNode root = mapper.createObjectNode();
        root.put("id", id);
        ObjectNode fields = mapper.createObjectNode();
        fields.put("System.WorkItemType", type);
        fields.put("System.Title", title);
        fields.put("System.State", state);
        if (assignedTo != null) {
            ObjectNode node = mapper.createObjectNode();
            node.put("displayName", assignedTo);
            fields.set("System.AssignedTo", node);
        }
        fields.put("System.IterationPath", iteration);
        fields.put("System.AreaPath", area);
        if (description != null) fields.put("System.Description", description);
        if (acceptance != null) fields.put("Microsoft.VSTS.Common.AcceptanceCriteria", acceptance);
        root.set("fields", fields);
        root.set("relations", mapper.createArrayNode());
        return root;
    }

    private JsonNode createResult(int id, String state, String url) {
        ObjectNode root = mapper.createObjectNode();
        root.put("id", id);
        ObjectNode fields = mapper.createObjectNode();
        fields.put("System.State", state);
        root.set("fields", fields);
        ObjectNode links = mapper.createObjectNode();
        ObjectNode html = mapper.createObjectNode();
        html.put("href", url);
        links.set("html", html);
        root.set("_links", links);
        return root;
    }

    private JsonNode wiqlResult(int... ids) {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode items = mapper.createArrayNode();
        for (int id : ids) {
            ObjectNode item = mapper.createObjectNode();
            item.put("id", id);
            items.add(item);
        }
        root.set("workItems", items);
        return root;
    }

    private JsonNode wiqlTreeResult(int... targetIds) {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode rels = mapper.createArrayNode();
        for (int id : targetIds) {
            ObjectNode rel = mapper.createObjectNode();
            ObjectNode target = mapper.createObjectNode();
            target.put("id", id);
            rel.set("target", target);
            rels.add(rel);
        }
        root.set("workItemRelations", rels);
        return root;
    }

    /** Each Object[] is: {id, type, title, state, assignedToDisplayName (nullable), iterationPath} */
    private JsonNode batchResultTyped(Object[]... items) {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode value = mapper.createArrayNode();
        for (Object[] item : items) {
            ObjectNode wi = mapper.createObjectNode();
            wi.put("id", (int) item[0]);
            ObjectNode fields = mapper.createObjectNode();
            fields.put("System.WorkItemType", (String) item[1]);
            fields.put("System.Title", (String) item[2]);
            fields.put("System.State", (String) item[3]);
            if (item[4] != null) {
                ObjectNode assignedTo = mapper.createObjectNode();
                assignedTo.put("displayName", (String) item[4]);
                fields.set("System.AssignedTo", assignedTo);
            }
            fields.put("System.IterationPath", (String) item[5]);
            wi.set("fields", fields);
            value.add(wi);
        }
        root.set("value", value);
        return root;
    }

    /** Each Object[] is: {id, title, state, assignedToDisplayName (nullable), iterationPath} */
    private JsonNode batchResult(Object[]... items) {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode value = mapper.createArrayNode();
        for (Object[] item : items) {
            ObjectNode wi = mapper.createObjectNode();
            wi.put("id", (int) item[0]);
            ObjectNode fields = mapper.createObjectNode();
            fields.put("System.Title", (String) item[1]);
            fields.put("System.State", (String) item[2]);
            if (item[3] != null) {
                ObjectNode assignedTo = mapper.createObjectNode();
                assignedTo.put("displayName", (String) item[3]);
                fields.set("System.AssignedTo", assignedTo);
            }
            fields.put("System.IterationPath", (String) item[4]);
            wi.set("fields", fields);
            value.add(wi);
        }
        root.set("value", value);
        return root;
    }
}
