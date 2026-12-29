package toolsroot.metabase;

import toolsroot.metabase.model.Environment;
import toolsroot.metabase.model.QueryDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryCatalogTest {

    @Test
    void throwsWhenExternalCatalogFileDoesNotExist() {
        assertThatThrownBy(() -> new QueryCatalog("/nonexistent/metabase-query-catalog-test.yaml"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Metabase query catalog not found at");
    }

    @Test
    void loadsCatalogFromExternalFile(@TempDir Path tempDir) throws IOException {
        Path catalogFile = write(tempDir, """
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
                """);

        QueryCatalog catalog = new QueryCatalog(catalogFile.toString());

        assertThat(catalog.serviceNames()).containsExactly("demo-service");
        assertThat(catalog.resolveDatabaseId("demo-service", Environment.INT)).isEqualTo(2);

        QueryDefinition query = catalog.getQuery("demo-service", "active_item_count");
        assertThat(query.params()).hasSize(1);
        assertThat(query.params().get(0).name()).isEqualTo("ownerId");
    }

    @Test
    void unknownServiceThrows(@TempDir Path tempDir) throws IOException {
        QueryCatalog catalog = new QueryCatalog(minimalCatalog(tempDir).toString());

        assertThatThrownBy(() -> catalog.getService("does-not-exist"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown service");
    }

    @Test
    void missingDatabaseForEnvironmentThrows(@TempDir Path tempDir) throws IOException {
        Path catalogFile = write(tempDir, """
                services:
                  semantic-linking-service:
                    databaseId:
                      int: 44
                    queries: []
                """);

        QueryCatalog catalog = new QueryCatalog(catalogFile.toString());

        assertThatThrownBy(() -> catalog.resolveDatabaseId("semantic-linking-service", Environment.PREPROD))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No database configured");
    }

    @Test
    void rejectsCatalogWithNonSelectStatement(@TempDir Path tempDir) throws IOException {
        Path catalogFile = write(tempDir, """
                services:
                  bad-service:
                    databaseId:
                      int: 1
                    queries:
                      - name: drop_table
                        description: not allowed
                        sql: "delete from foo"
                        params: []
                """);

        assertThatThrownBy(() -> new QueryCatalog(catalogFile.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must start with SELECT or WITH");
    }

    @Test
    void rejectsCatalogWithMultipleStatements(@TempDir Path tempDir) throws IOException {
        Path catalogFile = write(tempDir, """
                services:
                  bad-service:
                    databaseId:
                      int: 1
                    queries:
                      - name: stacked
                        description: not allowed
                        sql: "select 1; delete from foo"
                        params: []
                """);

        assertThatThrownBy(() -> new QueryCatalog(catalogFile.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected ';'");
    }

    private Path minimalCatalog(Path tempDir) throws IOException {
        return write(tempDir, """
                services:
                  some-service:
                    databaseId:
                      int: 1
                    queries: []
                """);
    }

    private Path write(Path tempDir, String content) throws IOException {
        Path file = tempDir.resolve("query-catalog.yaml");
        Files.writeString(file, content);
        return file;
    }
}
