package com.tsasfalvi.tools.bitbucket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tsasfalvi.tools.bitbucket.BitbucketClient;
import com.tsasfalvi.tools.bitbucket.BitbucketTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BitbucketToolsTest {

    @Mock
    BitbucketClient bitbucketClient;

    private BitbucketTools tools;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        tools = new BitbucketTools(bitbucketClient);
    }

    // -------------------------------------------------------------------------
    // get_pull_request
    // -------------------------------------------------------------------------

    @Test
    void getPullRequest_returnsFormattedMarkdown() throws Exception {
        when(bitbucketClient.getPullRequest("my-repo", 42)).thenReturn(
                pullRequest(42, "Add caching", "OPEN", "Alice",
                        "feature/cache", "main", "Implements LRU cache",
                        "https://bitbucket.org/ws/my-repo/pull-requests/42",
                        new String[]{"Bob", "Carol"}));

        String result = tools.get_pull_request(42, "my-repo");

        assertThat(result)
                .contains("# PR #42: Add caching")
                .contains("**Repository:** my-repo")
                .contains("**State:** OPEN")
                .contains("**Author:** Alice")
                .contains("**Source:** feature/cache")
                .contains("**Target:** main")
                .contains("**Reviewers:** Bob, Carol")
                .contains("**Link:** https://bitbucket.org/ws/my-repo/pull-requests/42")
                .contains("## Description")
                .contains("Implements LRU cache");
    }

    @Test
    void getPullRequest_blankRepo_returnsError() throws Exception {
        assertThat(tools.get_pull_request(1, ""))
                .startsWith("Error retrieving pull request")
                .contains("repoSlug is required");
        verifyNoInteractions(bitbucketClient);
    }

    @Test
    void getPullRequest_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.getPullRequest(anyString(), eq(404))).thenThrow(new RuntimeException("Not Found"));

        assertThat(tools.get_pull_request(404, "my-repo")).startsWith("Error retrieving pull request my-repo/#404");
    }

    // -------------------------------------------------------------------------
    // list_pull_requests
    // -------------------------------------------------------------------------

    @Test
    void listPullRequests_returnsFormattedList() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(pullRequest(10, "First PR", "OPEN", "Alice", "feat/a", "main", null, null, new String[]{}));
        values.add(pullRequest(20, "Second", "OPEN", "Bob", "feat/b", "develop", null, null, new String[]{}));
        page.set("values", values);
        when(bitbucketClient.listPullRequests("my-repo", "OPEN", "")).thenReturn(page);

        String result = tools.list_pull_requests("", "", "my-repo");

        assertThat(result)
                .contains("# Pull requests in my-repo (state=OPEN)")
                .contains("**#10** First PR [OPEN] — Alice (feat/a → main)")
                .contains("**#20** Second [OPEN] — Bob (feat/b → develop)");
    }

    @Test
    void listPullRequests_uppercasesStateAndPassesQuery() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        page.set("values", mapper.createArrayNode());
        when(bitbucketClient.listPullRequests("my-repo", "MERGED", "author.username=\"alice\""))
                .thenReturn(page);

        tools.list_pull_requests("merged", "author.username=\"alice\"", "my-repo");

        verify(bitbucketClient).listPullRequests("my-repo", "MERGED", "author.username=\"alice\"");
    }

    @Test
    void listPullRequests_invalidState_returnsErrorWithoutCallingClient() throws Exception {
        assertThat(tools.list_pull_requests("FOO", "", "my-repo"))
                .startsWith("Error listing pull requests in my-repo")
                .contains("state must be one of")
                .contains("FOO");
        verify(bitbucketClient, never()).listPullRequests(anyString(), anyString(), any());
    }

    @Test
    void listPullRequests_paginatedResponse_appendsPageInfoLine() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(pullRequest(1, "One", "OPEN", "A", "x", "main", null, null, new String[]{}));
        page.set("values", values);
        page.put("size", 123);
        page.put("page", 1);
        page.put("next", "https://api.bitbucket.org/2.0/.../pullrequests?page=2");
        when(bitbucketClient.listPullRequests("my-repo", "OPEN", "")).thenReturn(page);

        assertThat(tools.list_pull_requests("", "", "my-repo"))
                .contains("More results available beyond this page")
                .contains("of ~123 pull requests")
                .contains("page 1");
    }

    @Test
    void listPullRequests_unpaginatedResponse_omitsPageInfoLine() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(pullRequest(1, "One", "OPEN", "A", "x", "main", null, null, new String[]{}));
        page.set("values", values);
        when(bitbucketClient.listPullRequests("my-repo", "OPEN", "")).thenReturn(page);

        assertThat(tools.list_pull_requests("", "", "my-repo"))
                .doesNotContain("More results available");
    }

    @Test
    void listPullRequests_emptyResult_returnsNoneMessage() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        page.set("values", mapper.createArrayNode());
        when(bitbucketClient.listPullRequests(anyString(), anyString(), any())).thenReturn(page);

        assertThat(tools.list_pull_requests("OPEN", "", "my-repo"))
                .contains("No pull requests found in my-repo (state=OPEN)");
    }

    @Test
    void listPullRequests_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.listPullRequests(anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("boom"));

        assertThat(tools.list_pull_requests("OPEN", "", "my-repo"))
                .startsWith("Error listing pull requests in my-repo");
    }

    // -------------------------------------------------------------------------
    // list_pull_requests_by_user
    // -------------------------------------------------------------------------

    @Test
    void listPullRequestsByUser_returnsFormattedListWithRepo() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(prAcrossRepos(11, "Fix bug", "OPEN", "Alice", "feat/a", "main", "ws/repo-one"));
        values.add(prAcrossRepos(22, "Refactor", "OPEN", "Alice", "feat/b", "develop", "ws/repo-two"));
        page.set("values", values);
        when(bitbucketClient.listPullRequestsByUser("alice", "OPEN")).thenReturn(page);

        String result = tools.list_pull_requests_by_user("alice", "");

        assertThat(result)
                .contains("# Pull requests by alice (state=OPEN)")
                .contains("**ws/repo-one#11** Fix bug [OPEN] — Alice (feat/a → main)")
                .contains("**ws/repo-two#22** Refactor [OPEN] — Alice (feat/b → develop)");
    }

    @Test
    void listPullRequestsByUser_trimsUserAndUppercasesState() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        page.set("values", mapper.createArrayNode());
        when(bitbucketClient.listPullRequestsByUser("alice", "MERGED")).thenReturn(page);

        tools.list_pull_requests_by_user("  alice  ", "merged");

        verify(bitbucketClient).listPullRequestsByUser("alice", "MERGED");
    }

    @Test
    void listPullRequestsByUser_blankUser_returnsErrorWithoutCallingClient() throws Exception {
        assertThat(tools.list_pull_requests_by_user("", ""))
                .startsWith("Error listing pull requests for user")
                .contains("user is required");
        verify(bitbucketClient, never()).listPullRequestsByUser(anyString(), anyString());
    }

    @Test
    void listPullRequestsByUser_invalidState_returnsErrorWithoutCallingClient() throws Exception {
        assertThat(tools.list_pull_requests_by_user("alice", "FOO"))
                .startsWith("Error listing pull requests for user 'alice'")
                .contains("state must be one of")
                .contains("FOO");
        verify(bitbucketClient, never()).listPullRequestsByUser(anyString(), anyString());
    }

    @Test
    void listPullRequestsByUser_paginatedResponse_appendsPageInfoLine() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(prAcrossRepos(1, "One", "OPEN", "Alice", "x", "main", "ws/repo-one"));
        page.set("values", values);
        page.put("size", 80);
        page.put("page", 1);
        page.put("next", "https://api.bitbucket.org/2.0/pullrequests/alice?page=2");
        when(bitbucketClient.listPullRequestsByUser("alice", "OPEN")).thenReturn(page);

        assertThat(tools.list_pull_requests_by_user("alice", ""))
                .contains("More results available beyond this page")
                .contains("of ~80 pull requests");
    }

    @Test
    void listPullRequestsByUser_emptyResult_returnsNoneMessage() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        page.set("values", mapper.createArrayNode());
        when(bitbucketClient.listPullRequestsByUser("alice", "OPEN")).thenReturn(page);

        assertThat(tools.list_pull_requests_by_user("alice", ""))
                .contains("No pull requests found for user 'alice' (state=OPEN)");
    }

    @Test
    void listPullRequestsByUser_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.listPullRequestsByUser(anyString(), anyString()))
                .thenThrow(new RuntimeException("boom"));

        assertThat(tools.list_pull_requests_by_user("alice", "OPEN"))
                .startsWith("Error listing pull requests for user 'alice'");
    }

    // -------------------------------------------------------------------------
    // get_pull_request_diff_summary
    // -------------------------------------------------------------------------

    @Test
    void getPullRequestDiffSummary_returnsFileListWithTotals() throws Exception {
        ObjectNode diffstat = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(diffstatEntry("modified", "src/App.java", null, 12, 3));
        values.add(diffstatEntry("added", "README.md", null, 5, 0));
        diffstat.set("values", values);

        when(bitbucketClient.getPullRequestDiffstat("my-repo", 100)).thenReturn(diffstat);

        String result = tools.get_pull_request_diff_summary(100, "my-repo");

        assertThat(result)
                .contains("# Diff summary for my-repo PR #100")
                .contains("- [modified] src/App.java (+12/-3)")
                .contains("- [added] README.md (+5/-0)")
                .contains("**Totals:** 2 files, +17/-3 lines")
                .doesNotContain("## Unified diff")
                .doesNotContain("```diff");
        verify(bitbucketClient, never()).getPullRequestFileDiff(anyString(), anyInt(), anyString());
    }

    @Test
    void getPullRequestDiffSummary_paginatedDiffstat_appendsPageInfoLine() throws Exception {
        ObjectNode diffstat = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(diffstatEntry("modified", "src/App.java", null, 1, 1));
        diffstat.set("values", values);
        diffstat.put("size", 600);
        diffstat.put("page", 1);
        diffstat.put("next", "https://api.bitbucket.org/.../diffstat?page=2");
        when(bitbucketClient.getPullRequestDiffstat("my-repo", 100)).thenReturn(diffstat);

        assertThat(tools.get_pull_request_diff_summary(100, "my-repo"))
                .contains("More results available beyond this page")
                .contains("of ~600 files");
    }

    @Test
    void getPullRequestDiffSummary_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.getPullRequestDiffstat(anyString(), anyInt())).thenThrow(new RuntimeException("fail"));

        assertThat(tools.get_pull_request_diff_summary(1, "my-repo"))
                .startsWith("Error retrieving diff summary for my-repo/#1");
    }

    // -------------------------------------------------------------------------
    // get_pull_request_file_diff
    // -------------------------------------------------------------------------

    @Test
    void getPullRequestFileDiff_returnsFencedDiff() throws Exception {
        when(bitbucketClient.getPullRequestFileDiff("my-repo", 100, "src/App.java"))
                .thenReturn("diff --git a/src/App.java b/src/App.java\n+new line\n");

        String result = tools.get_pull_request_file_diff(100, "src/App.java", "my-repo");

        assertThat(result)
                .contains("# Diff for src/App.java in my-repo PR #100")
                .contains("```diff")
                .contains("diff --git a/src/App.java b/src/App.java")
                .contains("+new line");
    }

    @Test
    void getPullRequestFileDiff_emptyDiffBody_returnsHelpfulMessage() throws Exception {
        when(bitbucketClient.getPullRequestFileDiff("my-repo", 100, "unknown.txt")).thenReturn("");

        assertThat(tools.get_pull_request_file_diff(100, "unknown.txt", "my-repo"))
                .contains("No diff content for unknown.txt")
                .contains("path may not match");
    }

    @Test
    void getPullRequestFileDiff_blankPath_returnsErrorWithoutCallingClient() throws Exception {
        assertThat(tools.get_pull_request_file_diff(100, "", "my-repo"))
                .startsWith("Error retrieving file diff")
                .contains("path is required");
        verify(bitbucketClient, never()).getPullRequestFileDiff(anyString(), anyInt(), anyString());
    }

    @Test
    void getPullRequestFileDiff_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.getPullRequestFileDiff(anyString(), anyInt(), anyString()))
                .thenThrow(new RuntimeException("api down"));

        assertThat(tools.get_pull_request_file_diff(1, "src/X.java", "my-repo"))
                .startsWith("Error retrieving file diff for my-repo/#1 path 'src/X.java'");
    }

    // -------------------------------------------------------------------------
    // get_pull_request_comments
    // -------------------------------------------------------------------------

    @Test
    void getPullRequestComments_returnsFormattedComments() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(comment("Alice", "2024-01-01T10:00:00Z", "Looks good!", false, null, 0));
        values.add(comment("Bob",   "2024-01-02T11:00:00Z", "Nit on line 42", false, "src/App.java", 42));
        values.add(comment("Spam",  "2024-01-03T12:00:00Z", "deleted text",   true,  null, 0));
        page.set("values", values);
        when(bitbucketClient.getPullRequestComments("my-repo", 5)).thenReturn(page);

        String result = tools.get_pull_request_comments(5, "my-repo");

        assertThat(result)
                .contains("# Comments for my-repo PR #5")
                .contains("## Alice — 2024-01-01T10:00:00Z")
                .contains("Looks good!")
                .contains("## Bob — 2024-01-02T11:00:00Z (inline on src/App.java:42)")
                .contains("Nit on line 42")
                .doesNotContain("deleted text");
    }

    @Test
    void getPullRequestComments_paginatedResponse_appendsPageInfoLine() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(comment("Alice", "2024-01-01T10:00:00Z", "Looks good!", false, null, 0));
        page.set("values", values);
        page.put("size", 250);
        page.put("page", 1);
        page.put("next", "https://api.bitbucket.org/.../comments?page=2");
        when(bitbucketClient.getPullRequestComments("my-repo", 5)).thenReturn(page);

        assertThat(tools.get_pull_request_comments(5, "my-repo"))
                .contains("Looks good!")
                .contains("More results available beyond this page")
                .contains("of ~250 comments");
    }

    @Test
    void getPullRequestComments_emptyOrAllDeleted_returnsEmptyMessage() throws Exception {
        ObjectNode page = mapper.createObjectNode();
        ArrayNode values = mapper.createArrayNode();
        values.add(comment("Spam", "2024-01-03T12:00:00Z", "gone", true, null, 0));
        page.set("values", values);
        when(bitbucketClient.getPullRequestComments("my-repo", 5)).thenReturn(page);

        assertThat(tools.get_pull_request_comments(5, "my-repo"))
                .contains("No comments found for my-repo PR #5");
    }

    @Test
    void getPullRequestComments_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.getPullRequestComments(anyString(), anyInt())).thenThrow(new RuntimeException("api"));

        assertThat(tools.get_pull_request_comments(5, "my-repo"))
                .startsWith("Error retrieving comments for my-repo/#5");
    }

    // -------------------------------------------------------------------------
    // add_pull_request_comment
    // -------------------------------------------------------------------------

    @Test
    void addPullRequestComment_returnsSuccessMessage() throws Exception {
        ObjectNode created = mapper.createObjectNode();
        created.put("id", 99);
        ObjectNode user = mapper.createObjectNode();
        user.put("display_name", "Alice");
        created.set("user", user);
        created.put("created_on", "2024-02-01T12:00:00Z");
        when(bitbucketClient.addPullRequestComment("my-repo", 20, "Hello")).thenReturn(created);

        assertThat(tools.add_pull_request_comment(20, "Hello", "my-repo"))
                .contains("Comment #99 added to my-repo PR #20")
                .contains("by Alice")
                .contains("at 2024-02-01T12:00:00Z");
    }

    @Test
    void addPullRequestComment_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.addPullRequestComment(anyString(), anyInt(), anyString()))
                .thenThrow(new RuntimeException("denied"));

        assertThat(tools.add_pull_request_comment(20, "text", "my-repo"))
                .startsWith("Error adding comment to my-repo/#20");
    }

    // -------------------------------------------------------------------------
    // add_pull_request_inline_comment
    // -------------------------------------------------------------------------

    @Test
    void addPullRequestInlineComment_returnsSuccessMessage() throws Exception {
        ObjectNode created = mapper.createObjectNode();
        created.put("id", 555);
        ObjectNode user = mapper.createObjectNode();
        user.put("display_name", "Alice");
        created.set("user", user);
        when(bitbucketClient.addPullRequestInlineComment("my-repo", 20, "src/App.java", 42, "Nit"))
                .thenReturn(created);

        assertThat(tools.add_pull_request_inline_comment(20, "src/App.java", 42, "Nit", "my-repo"))
                .contains("Inline comment #555 added to my-repo PR #20 on src/App.java:42")
                .contains("by Alice");
    }

    @Test
    void addPullRequestInlineComment_blankPath_returnsErrorWithoutCallingClient() throws Exception {
        assertThat(tools.add_pull_request_inline_comment(1, "", 10, "Hi", "my-repo"))
                .startsWith("Error adding inline comment")
                .contains("path is required");
        verify(bitbucketClient, never()).addPullRequestInlineComment(anyString(), anyInt(), anyString(), anyInt(), anyString());
    }

    @Test
    void addPullRequestInlineComment_nonPositiveLine_returnsErrorWithoutCallingClient() throws Exception {
        assertThat(tools.add_pull_request_inline_comment(1, "src/X.java", 0, "Hi", "my-repo"))
                .startsWith("Error adding inline comment")
                .contains("line must be a positive 1-indexed line number");
        verify(bitbucketClient, never()).addPullRequestInlineComment(anyString(), anyInt(), anyString(), anyInt(), anyString());
    }

    @Test
    void addPullRequestInlineComment_onException_returnsErrorMessage() throws Exception {
        when(bitbucketClient.addPullRequestInlineComment(anyString(), anyInt(), anyString(), anyInt(), anyString()))
                .thenThrow(new RuntimeException("forbidden"));

        assertThat(tools.add_pull_request_inline_comment(20, "src/X.java", 5, "Hi", "my-repo"))
                .startsWith("Error adding inline comment to my-repo/#20 on src/X.java:5");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private JsonNode pullRequest(int id, String title, String state, String authorName,
                                 String src, String dst, String description,
                                 String htmlLink, String[] reviewerNames) {
        ObjectNode pr = mapper.createObjectNode();
        pr.put("id", id);
        pr.put("title", title);
        pr.put("state", state);

        ObjectNode author = mapper.createObjectNode();
        author.put("display_name", authorName);
        pr.set("author", author);

        ObjectNode source = mapper.createObjectNode();
        ObjectNode srcBranch = mapper.createObjectNode();
        srcBranch.put("name", src);
        source.set("branch", srcBranch);
        pr.set("source", source);

        ObjectNode destination = mapper.createObjectNode();
        ObjectNode dstBranch = mapper.createObjectNode();
        dstBranch.put("name", dst);
        destination.set("branch", dstBranch);
        pr.set("destination", destination);

        if (description != null) pr.put("description", description);

        if (htmlLink != null) {
            ObjectNode links = mapper.createObjectNode();
            ObjectNode html = mapper.createObjectNode();
            html.put("href", htmlLink);
            links.set("html", html);
            pr.set("links", links);
        }

        ArrayNode reviewers = mapper.createArrayNode();
        for (String name : reviewerNames) {
            ObjectNode r = mapper.createObjectNode();
            r.put("display_name", name);
            reviewers.add(r);
        }
        pr.set("reviewers", reviewers);

        return pr;
    }

    private JsonNode prAcrossRepos(int id, String title, String state, String authorName,
                                   String src, String dst, String repoFullName) {
        ObjectNode pr = (ObjectNode) pullRequest(id, title, state, authorName, src, dst, null, null, new String[]{});
        ObjectNode destination = (ObjectNode) pr.path("destination");
        ObjectNode repository = mapper.createObjectNode();
        repository.put("full_name", repoFullName);
        destination.set("repository", repository);
        return pr;
    }

    private JsonNode diffstatEntry(String status, String newPath, String oldPath, int added, int removed) {
        ObjectNode entry = mapper.createObjectNode();
        entry.put("status", status);
        entry.put("lines_added", added);
        entry.put("lines_removed", removed);
        if (newPath != null) {
            ObjectNode n = mapper.createObjectNode();
            n.put("path", newPath);
            entry.set("new", n);
        }
        if (oldPath != null) {
            ObjectNode o = mapper.createObjectNode();
            o.put("path", oldPath);
            entry.set("old", o);
        }
        return entry;
    }

    private JsonNode comment(String author, String createdOn, String text, boolean deleted,
                             String inlinePath, int inlineLine) {
        ObjectNode c = mapper.createObjectNode();
        ObjectNode user = mapper.createObjectNode();
        user.put("display_name", author);
        c.set("user", user);
        c.put("created_on", createdOn);
        ObjectNode content = mapper.createObjectNode();
        content.put("raw", text);
        c.set("content", content);
        if (deleted) c.put("deleted", true);
        if (inlinePath != null) {
            ObjectNode inline = mapper.createObjectNode();
            inline.put("path", inlinePath);
            inline.put("to", inlineLine);
            c.set("inline", inline);
        }
        return c;
    }
}
