package toolsroot.sentry;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SentryToolsTest {

    @Mock
    SentryClient client;

    private SentryTools tools;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        tools = new SentryTools(client);
    }

    @Test
    void listMonitors_rendersOneRowPerEnvironment() throws Exception {
        when(client.listMonitors("nightly")).thenReturn(mapper.readTree("""
                [{"slug":"nightly-import-int","status":"ok","environments":[
                  {"name":"int","status":"ok","lastCheckIn":"2026-12-07T10:05:00Z","nextCheckIn":"2026-12-07T11:05:00Z"}]}]
                """));

        CallToolResult result = tools.list_monitors("nightly");

        assertThat(result.isError()).isFalse();
        assertThat(text(result))
                .contains("| nightly-import-int | int | ok | 2026-12-07T10:05:00Z | 2026-12-07T11:05:00Z |");
    }

    @Test
    void listMonitors_monitorWithoutEnvironmentsStillShowsARow() throws Exception {
        when(client.listMonitors(null)).thenReturn(mapper.readTree("""
                [{"slug":"never-ran","status":"active","environments":[]}]
                """));

        assertThat(text(tools.list_monitors(null))).contains("| never-ran | - | active | - | - |");
    }

    @Test
    void listIssues_usesUnresolvedAsDefaultQuery() throws Exception {
        when(client.listIssues("ets", "is:unresolved", null, 20)).thenReturn(mapper.readTree("""
                [{"id":"1","shortId":"ETS-1","level":"error","count":"5","userCount":0,
                  "lastSeen":"2026-12-07T09:00:00Z","title":"a | b"}]
                """));

        assertThat(text(tools.list_issues("ets", null, null, null)))
                .contains("| 1 | ETS-1 | error | 5 | 0 | 2026-12-07T09:00:00Z | a \\| b |");
    }

    @Test
    void clientFailure_isReportedWithErrorFlag() throws Exception {
        when(client.getMonitor("x")).thenThrow(new IllegalStateException("Sentry API returned HTTP 403"));

        CallToolResult result = tools.get_monitor("x");

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).contains("HTTP 403");
    }

    @Test
    void client_rejectsIdentifiersThatCouldChangeThePath() {
        SentryClient realClient = new SentryClient("https://sentry.invalid", "token", "org");

        assertThatThrownBy(() -> realClient.getMonitor("../projects"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String text(CallToolResult result) {
        return ((TextContent) result.content().get(0)).text();
    }
}
