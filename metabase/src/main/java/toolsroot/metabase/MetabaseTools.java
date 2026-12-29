package toolsroot.metabase;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import toolsroot.metabase.model.Environment;
import toolsroot.metabase.model.LocalDatabase;
import toolsroot.metabase.model.QueryDefinition;
import toolsroot.metabase.model.QueryParam;
import toolsroot.metabase.model.ServiceConfig;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
@Component
public class MetabaseTools {
    private static final Logger log = LoggerFactory.getLogger(MetabaseTools.class);
    private final QueryCatalog catalog;
    private final MetabaseClient metabaseClient;
    private final LocalDatabaseClient localDatabaseClient;
    private final LocalDatabaseProperties localDatabases;
    private final ObjectMapper objectMapper = new ObjectMapper();
    public MetabaseTools(QueryCatalog catalog, MetabaseClient metabaseClient,
                         LocalDatabaseClient localDatabaseClient, LocalDatabaseProperties localDatabases) {
        this.catalog = catalog;
        this.metabaseClient = metabaseClient;
        this.localDatabaseClient = localDatabaseClient;
        this.localDatabases = localDatabases;
    }
    @McpTool(description = "List the Metabase environments this server can query.")
    public CallToolResult list_environments() {
        StringBuilder sb = new StringBuilder("# Environments\n\n");
        for (Environment env : Environment.values()) {
            sb.append("- ").append(env.lowercase()).append("\n");
        }
        return ToolResults.ok(sb.toString());
    }
    @McpTool(description = "List the services (and their resolved Metabase database id) available for a given " +
            "environment. Use one of these service names with list_queries / run_query.")
    public CallToolResult list_services(
            @McpToolParam(description = "Environment: 'int', 'preprod' or 'local'") String environment) {
        try {
            Environment env = Environment.fromString(environment);
            log.info("list_services called for environment={}", env.lowercase());
            StringBuilder sb = new StringBuilder("# Services (" + env.lowercase() + ")\n\n");
            for (String serviceName : catalog.serviceNames()) {
                ServiceConfig service = catalog.getService(serviceName);
                if (env == Environment.LOCAL) {
                    if (localDatabases.database(serviceName).isPresent()) {
                        sb.append("- **").append(serviceName).append("** (local docker database, ")
                                .append(service.queries().size()).append(" queries)\n");
                    } else {
                        sb.append("- ~~").append(serviceName).append("~~ (not available in local)\n");
                    }
                    continue;
                }
                var dbId = service.databaseId(env);
                if (dbId.isPresent()) {
                    sb.append("- **").append(serviceName).append("** (database id ").append(dbId.get())
                            .append(", ").append(service.queries().size()).append(" queries)\n");
                } else {
                    sb.append("- ~~").append(serviceName).append("~~ (not available in ")
                            .append(env.lowercase()).append(")\n");
                }
            }
            return ToolResults.ok(sb.toString());
        } catch (Exception e) {
            log.error("list_services environment='{}' failed", environment, e);
            return ToolResults.error("Error listing services: " + e.getMessage());
        }
    }
    @McpTool(description = "List the named, pre-approved queries available for a service, with their description " +
            "and parameter list. Use a query name with run_query. No raw SQL is ever exposed or accepted.")
    public CallToolResult list_queries(
            @McpToolParam(description = "Service name, as returned by list_services") String service) {
        try {
            ServiceConfig serviceConfig = catalog.getService(service);
            log.info("list_queries called for service={}", service);
            if (serviceConfig.queries().isEmpty()) {
                return ToolResults.ok("No catalog queries defined yet for service '" + service + "'.");
            }
            StringBuilder sb = new StringBuilder("# Queries for " + service + "\n\n");
            for (QueryDefinition query : serviceConfig.queries()) {
                sb.append("## ").append(query.name()).append("\n");
                sb.append(query.description()).append("\n");
                if (query.params().isEmpty()) {
                    sb.append("_No parameters._\n\n");
                } else {
                    sb.append("Parameters:\n");
                    for (QueryParam param : query.params()) {
                        sb.append("- `").append(param.name()).append("` (").append(param.type()).append("): ")
                                .append(param.description()).append("\n");
                    }
                    sb.append("\n");
                }
            }
            return ToolResults.ok(sb.toString());
        } catch (Exception e) {
            log.error("list_queries service='{}' failed", service, e);
            return ToolResults.error("Error listing queries for '" + service + "': " + e.getMessage());
        }
    }
    @McpTool(description = "Run a named, pre-approved query from the catalog against Metabase. Only catalog-known " +
            "service/query names are accepted — arbitrary SQL cannot be executed. Results are capped at 100 rows.")
    public CallToolResult run_query(
            @McpToolParam(description = "Environment: 'int', 'preprod' or 'local'") String environment,
            @McpToolParam(description = "Service name, as returned by list_services") String service,
            @McpToolParam(description = "Query name, as returned by list_queries") String queryName,
            @McpToolParam(description = "JSON object of query parameters, e.g. {\"ownerId\": \"42\"}. " +
                    "Use '{}' if the query takes no parameters.") String paramsJson) {
        try {
            Environment env = Environment.fromString(environment);
            QueryDefinition query = catalog.getQuery(service, queryName);
            Map<String, String> params = parseParams(paramsJson);
            validateParams(query, params);
            log.info("run_query environment={} service={} query={} paramNames={}",
                    env.lowercase(), service, queryName, params.keySet());
            JsonNode result;
            if (env == Environment.LOCAL) {
                LocalDatabase database = localDatabases.database(service).orElseThrow(() ->
                        new IllegalArgumentException("No local database configured for service '" + service
                                + "' (metabase.local.services." + service + " in ~/.config/tools-root/metabase-mcp.yaml)"));
                result = localDatabaseClient.runQuery(database, query, params);
            } else {
                result = metabaseClient.runQuery(env, catalog.resolveDatabaseId(service, env), query, params);
            }
            return ToolResults.ok(formatResult(env, service, query, result));
        } catch (Exception e) {
            log.error("run_query environment='{}' service='{}' query='{}' failed", environment, service, queryName, e);
            return ToolResults.error("Error running query '" + queryName + "' for service '" + service + "': " + e.getMessage());
        }
    }
    private Map<String, String> parseParams(String paramsJson) throws Exception {
        if (paramsJson == null || paramsJson.isBlank()) {
            return Map.of();
        }
        JsonNode node = objectMapper.readTree(paramsJson);
        if (!node.isObject()) {
            throw new IllegalArgumentException("paramsJson must be a JSON object, e.g. {\"key\": \"value\"}");
        }
        Map<String, String> result = new LinkedHashMap<>();
        node.properties().forEach(e -> result.put(e.getKey(), e.getValue().asText()));
        return result;
    }
    private void validateParams(QueryDefinition query, Map<String, String> supplied) {
        Set<String> declaredNames = query.params().stream().map(QueryParam::name).collect(java.util.stream.Collectors.toSet());
        for (String key : supplied.keySet()) {
            if (!declaredNames.contains(key)) {
                throw new IllegalArgumentException("Unknown parameter '" + key + "' for query '" + query.name()
                        + "', expected one of " + declaredNames);
            }
        }
        for (QueryParam param : query.params()) {
            String value = supplied.get(param.name());
            if (value == null) {
                throw new IllegalArgumentException("Missing required parameter '" + param.name()
                        + "' for query '" + query.name() + "'");
            }
            if ("number".equalsIgnoreCase(param.type())) {
                try {
                    Double.parseDouble(value);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Parameter '" + param.name()
                            + "' must be numeric, got '" + value + "'");
                }
            }
        }
    }
    private String formatResult(Environment env, String service, QueryDefinition query, JsonNode result) {
        JsonNode data = result.path("data");
        JsonNode cols = data.path("cols");
        JsonNode rows = data.path("rows");
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(query.name()).append(" (").append(service).append(", ")
                .append(env.lowercase()).append(")\n\n");
        sb.append("## SQL executed\n\n");
        sb.append("```sql\n").append(query.sql()).append("\n```\n\n");
        if (!rows.isArray() || rows.isEmpty()) {
            sb.append("(no rows returned)\n");
            return sb.toString();
        }
        StringBuilder header = new StringBuilder("|");
        StringBuilder separator = new StringBuilder("|");
        for (JsonNode col : cols) {
            String name = col.path("display_name").asText(col.path("name").asText(""));
            header.append(" ").append(name).append(" |");
            separator.append(" --- |");
        }
        sb.append(header).append("\n").append(separator).append("\n");
        for (JsonNode row : rows) {
            sb.append("|");
            for (JsonNode cell : row) {
                sb.append(" ").append(cell.isNull() ? "" : cell.asText()).append(" |");
            }
            sb.append("\n");
        }
        sb.append("\n_").append(rows.size()).append(" row(s)_\n");
        return sb.toString();
    }
}
