package toolsroot.opensearch;

import toolsroot.opensearch.model.Environment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class OpenSearchTools {

    private static final Logger log = LoggerFactory.getLogger(OpenSearchTools.class);

    private final OpenSearchClient client;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OpenSearchTools(OpenSearchClient client) {
        this.client = client;
    }

    @McpTool(description = "List the OpenSearch environments this server can query (read-only).")
    public String list_environments() {
        StringBuilder sb = new StringBuilder("# Environments\n\n");
        for (Environment env : Environment.values()) {
            sb.append("- ").append(env.lowercase()).append("\n");
        }
        return sb.toString();
    }

    @McpTool(description = "List indices (name, health, status, doc count, size) matching a pattern. Read-only.")
    public String list_indices(
            @McpToolParam(description = "Environment: 'int' or 'preprod'") String environment,
            @McpToolParam(description = "Index name or wildcard pattern, e.g. 'products-*'. Use '*' for all.") String pattern) {
        try {
            Environment env = Environment.fromString(environment);
            JsonNode result = client.catIndices(env, RequestValidator.index(pattern));
            StringBuilder sb = new StringBuilder("# Indices (" + env.lowercase() + ")\n\n");
            sb.append("| index | health | status | docs | size |\n| --- | --- | --- | --- | --- |\n");
            for (JsonNode row : result) {
                sb.append("| ").append(row.path("index").asText())
                        .append(" | ").append(row.path("health").asText())
                        .append(" | ").append(row.path("status").asText())
                        .append(" | ").append(row.path("docs.count").asText())
                        .append(" | ").append(row.path("store.size").asText()).append(" |\n");
            }
            return sb.toString();
        } catch (Exception e) {
            log.error("list_indices environment='{}' pattern='{}' failed", environment, pattern, e);
            return "Error listing indices: " + e.getMessage();
        }
    }

    @McpTool(description = "Get the field mapping of an index (read-only).")
    public String get_mapping(
            @McpToolParam(description = "Environment: 'int' or 'preprod'") String environment,
            @McpToolParam(description = "Index name or alias") String index) {
        try {
            Environment env = Environment.fromString(environment);
            JsonNode result = client.mapping(env, RequestValidator.index(index));
            return "```json\n" + pretty(result) + "\n```";
        } catch (Exception e) {
            log.error("get_mapping environment='{}' index='{}' failed", environment, index, e);
            return "Error getting mapping: " + e.getMessage();
        }
    }

    @McpTool(description = "Run a read-only search (POST /{index}/_search) with an OpenSearch query-DSL body. " +
            "Hits are capped at 100 (size defaults to 10).")
    public String search(
            @McpToolParam(description = "Environment: 'int' or 'preprod'") String environment,
            @McpToolParam(description = "Index name, alias or wildcard pattern") String index,
            @McpToolParam(description = "Query DSL JSON object, e.g. {\"query\":{\"term\":{\"code\":\"X\"}},\"size\":5}. " +
                    "Blank means match_all.") String bodyJson) {
        try {
            Environment env = Environment.fromString(environment);
            String idx = RequestValidator.index(index);
            String body = RequestValidator.searchBody(objectMapper, bodyJson, client.maxHits());
            JsonNode result = client.search(env, idx, body);
            JsonNode hits = result.path("hits");
            StringBuilder sb = new StringBuilder("# search " + idx + " (" + env.lowercase() + ")\n\n");
            sb.append("total: ").append(hits.path("total").path("value").asText("?"))
                    .append(", took: ").append(result.path("took").asText("?")).append("ms\n\n");
            if (result.has("aggregations")) {
                sb.append("## aggregations\n```json\n").append(pretty(result.path("aggregations"))).append("\n```\n\n");
            }
            sb.append("## hits\n```json\n").append(pretty(hits.path("hits"))).append("\n```\n");
            return sb.toString();
        } catch (Exception e) {
            log.error("search environment='{}' index='{}' failed", environment, index, e);
            return "Error searching '" + index + "': " + e.getMessage();
        }
    }

    @McpTool(description = "Count documents matching an optional query (POST /{index}/_count). Read-only.")
    public String count(
            @McpToolParam(description = "Environment: 'int' or 'preprod'") String environment,
            @McpToolParam(description = "Index name, alias or wildcard pattern") String index,
            @McpToolParam(description = "JSON object with optional 'query', e.g. {\"query\":{\"term\":{\"code\":\"X\"}}}. " +
                    "Blank counts all documents.") String bodyJson) {
        try {
            Environment env = Environment.fromString(environment);
            String idx = RequestValidator.index(index);
            JsonNode result = client.count(env, idx, RequestValidator.countBody(objectMapper, bodyJson));
            return "count(" + idx + ", " + env.lowercase() + ") = " + result.path("count").asText("?");
        } catch (Exception e) {
            log.error("count environment='{}' index='{}' failed", environment, index, e);
            return "Error counting '" + index + "': " + e.getMessage();
        }
    }

    private String pretty(JsonNode node) {
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node);
    }
}
