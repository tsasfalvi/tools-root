package toolsroot.metabase;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import toolsroot.metabase.model.Environment;
import toolsroot.metabase.model.LocalDatabase;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MetabaseToolsTest {

    @TempDir
    Path tempDir;

    @Mock
    MetabaseClient metabaseClient;

    @Mock
    LocalDatabaseClient localDatabaseClient;

    private MetabaseTools tools;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws IOException {
        Path catalogFile = tempDir.resolve("query-catalog.yaml");
        Files.writeString(catalogFile, """
                services:
                  demo-service:
                    databaseId:
                      int: 2
                      preprod: 2
                    queries:
                      - name: active_item_count
                        description: Count currently-valid price rows for a company.
                        sql: "select count(*) from item where owner_id = {{ownerId}}"
                        params:
                          - name: ownerId
                            type: string
                            description: Company number
                  semantic-linking-service:
                    databaseId:
                      int: 44
                    queries: []
                """);

        QueryCatalog catalog = new QueryCatalog(catalogFile.toString());
        tools = new MetabaseTools(catalog, metabaseClient, localDatabaseClient,
                new LocalDatabaseProperties(Map.of("demo-service",
                        new LocalDatabase("jdbc:postgresql://localhost:5433/postgres", "u", "p", "/tmp", "db"))));
    }

    @Test
    void listEnvironments_listsIntAndPreprod() {
        String result = text(tools.list_environments());

        assertThat(result).contains("int").contains("preprod");
    }

    @Test
    void listServices_showsDatabaseIdForEnvironment() {
        String result = text(tools.list_services("int"));

        assertThat(result).contains("demo-service").contains("database id 2");
    }

    @Test
    void listServices_marksUnavailableServiceForEnvironment() {
        String result = text(tools.list_services("preprod"));

        assertThat(result).contains("semantic-linking-service").contains("not available in preprod");
    }

    @Test
    void listQueries_showsParams() {
        String result = text(tools.list_queries("demo-service"));

        assertThat(result).contains("active_item_count").contains("ownerId");
    }

    @Test
    void runQuery_success_returnsMarkdownTable() throws Exception {
        JsonNode datasetResponse = mapper.readTree("""
                {
                  "data": {
                    "cols": [{"display_name": "count", "name": "count"}],
                    "rows": [[42]]
                  }
                }
                """);
        when(metabaseClient.runQuery(eq(Environment.INT), eq(2), any(), eq(Map.of("ownerId", "42"))))
                .thenReturn(datasetResponse);

        String result = text(tools.run_query("int", "demo-service", "active_item_count", "{\"ownerId\": \"42\"}"));

        assertThat(result)
                .contains("active_item_count")
                .contains("| count |")
                .contains("| 42 |")
                .contains("1 row(s)");
    }

    @Test
    void runQuery_local_usesLocalDatabaseClientNotMetabase() throws Exception {
        JsonNode dataset = mapper.readTree("""
                {"data": {"cols": [{"display_name": "count", "name": "count"}], "rows": [[7]]}}
                """);
        when(localDatabaseClient.runQuery(any(LocalDatabase.class), any(), eq(Map.of("ownerId", "42"))))
                .thenReturn(dataset);

        String result = text(tools.run_query("local", "demo-service", "active_item_count", "{\"ownerId\": \"42\"}"));

        assertThat(result).contains("| 7 |").contains("demo-service, local");
        verify(metabaseClient, never()).runQuery(any(), anyInt(), any(), any());
    }

    @Test
    void runQuery_local_serviceWithoutLocalDatabase_returnsError() {
        String result = text(tools.run_query("local", "semantic-linking-service", "x", "{}"));

        assertThat(result).contains("Error");
    }

    @Test
    void listServices_local_showsOnlyConfiguredServices() {
        String result = text(tools.list_services("local"));

        assertThat(result).contains("**demo-service** (local docker database")
                .contains("~~semantic-linking-service~~ (not available in local)");
    }

    @Test
    void runQuery_unknownParam_returnsErrorWithoutCallingClient() throws Exception {
        String result = text(tools.run_query("int", "demo-service", "active_item_count", "{\"bogus\": \"x\"}"));

        assertThat(result).contains("Error").contains("Unknown parameter 'bogus'");
        verify(metabaseClient, never()).runQuery(any(), anyInt(), any(), any());
    }

    @Test
    void runQuery_missingRequiredParam_returnsErrorWithoutCallingClient() throws Exception {
        String result = text(tools.run_query("int", "demo-service", "active_item_count", "{}"));

        assertThat(result).contains("Error").contains("Missing required parameter 'ownerId'");
        verify(metabaseClient, never()).runQuery(any(), anyInt(), any(), any());
    }

    @Test
    void runQuery_unknownService_returnsError() throws Exception {
        String result = text(tools.run_query("int", "does-not-exist", "whatever", "{}"));

        assertThat(result).contains("Error").contains("Unknown service");
    }

    private static String text(CallToolResult result) {
        return ((TextContent) result.content().get(0)).text();
    }
}
