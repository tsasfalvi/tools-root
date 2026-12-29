package toolsroot.metabase;

import toolsroot.metabase.model.Environment;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Opt-in write path: executes ONE single-row INSERT file, given by path.
 * Only registered when import.from-files.enabled=true (default false).
 * Guards: .sql file only; statement must be a single INSERT INTO <table> ... ON CONFLICT DO NOTHING.
 */
@Component
@ConditionalOnProperty(name = "import.from-files.enabled", havingValue = "true")
public class FileImportTools {

    private static final Logger log = LoggerFactory.getLogger(FileImportTools.class);
    private static final String PREFIX = "INSERT INTO ";
    private static final String SUFFIX = "ON CONFLICT DO NOTHING;";

    private final QueryCatalog catalog;
    private final MetabaseClient metabaseClient;

    public FileImportTools(QueryCatalog catalog, MetabaseClient metabaseClient) {
        this.catalog = catalog;
        this.metabaseClient = metabaseClient;
    }

    @McpTool(description = "Execute ONE single-row INSERT .sql file against Metabase. The file must contain " +
            "exactly one 'INSERT INTO <table> ... ON CONFLICT DO NOTHING;' statement; anything else is rejected.")
    public CallToolResult import_file(
            @McpToolParam(description = "Environment: 'int' or 'preprod' (not 'local')") String environment,
            @McpToolParam(description = "Service name, as returned by list_services (resolves the database)") String service,
            @McpToolParam(description = "Absolute path of the .sql file on the host running this server") String filePath) {
        try {
            Environment env = Environment.fromString(environment);
            if (filePath == null || !filePath.endsWith(".sql")) {
                throw new IllegalArgumentException("filePath must point to a .sql file");
            }
            Path file = Path.of(filePath).toAbsolutePath().normalize();
            if (!Files.isRegularFile(file)) {
                throw new IllegalArgumentException("File not found: " + file);
            }
            String sql = Files.readString(file, StandardCharsets.UTF_8).strip();
            validate(sql);
            int databaseId = catalog.resolveDatabaseId(service, env);
            log.info("import_file environment={} service={} file={}", env.lowercase(), service, file);
            metabaseClient.executeRaw(env, databaseId, sql);
            return ToolResults.ok("Executed " + file.getFileName() + " on " + env.lowercase() + " (" + service + ").");
        } catch (Exception e) {
            log.error("import_file environment='{}' service='{}' file='{}' failed", environment, service, filePath, e);
            return ToolResults.error("Error importing '" + filePath + "': " + e.getMessage());
        }
    }

    private void validate(String sql) {
        if (!sql.startsWith(PREFIX) || !sql.endsWith(SUFFIX)) {
            throw new IllegalArgumentException("Statement must start with '" + PREFIX.trim()
                    + "' and end with '" + SUFFIX + "'");
        }
        // exactly one statement: the only ';' outside quotes is the final one
        boolean inQuote = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'') {
                inQuote = !inQuote; // '' escapes toggle twice, net unchanged
            } else if (c == ';' && !inQuote && i != sql.length() - 1) {
                throw new IllegalArgumentException("File contains more than one statement");
            }
        }
        if (inQuote) {
            throw new IllegalArgumentException("Unbalanced quotes in statement");
        }
    }
}
