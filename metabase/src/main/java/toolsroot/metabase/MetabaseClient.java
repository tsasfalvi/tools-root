package toolsroot.metabase;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import toolsroot.metabase.model.Environment;
import toolsroot.metabase.model.QueryDefinition;
import toolsroot.metabase.model.QueryParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Talks to Metabase's session-auth + /api/dataset endpoints. Every query executed
 * here comes from the {@link QueryCatalog} (already validated as read-only) — this
 * class never accepts raw ad-hoc SQL.
 */
@Component
public class MetabaseClient {

    private static final Logger log = LoggerFactory.getLogger(MetabaseClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String username;
    private final Map<Environment, String> baseUrls;
    private final Map<Environment, String> passwords;
    private final Map<Environment, String> sessionTokens = new ConcurrentHashMap<>();
    private final Map<Environment, RateLimiter> rateLimiters = new ConcurrentHashMap<>();
    private final int maxRows;

    public MetabaseClient(
            @Value("${METABASE_USERNAME}") String username,
            @Value("${METABASE_INT_BASE_URL}") String intBaseUrl,
            @Value("${METABASE_INT_PASSWORD}") String intPassword,
            @Value("${METABASE_PREPROD_BASE_URL}") String preprodBaseUrl,
            @Value("${METABASE_PREPROD_PASSWORD}") String preprodPassword,
            @Value("${metabase.max-rows}") int maxRows,
            @Value("${metabase.max-queries-per-minute}") int maxQueriesPerMinute) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.objectMapper = new ObjectMapper();
        this.username = username;
        this.baseUrls = Map.of(Environment.INT, stripTrailingSlash(intBaseUrl), Environment.PREPROD, stripTrailingSlash(preprodBaseUrl));
        this.passwords = Map.of(Environment.INT, intPassword, Environment.PREPROD, preprodPassword);
        this.maxRows = maxRows;
        for (Environment env : Environment.values()) {
            rateLimiters.put(env, new RateLimiter(maxQueriesPerMinute));
        }
        log.info("Initialized Metabase client (maxRows={}, maxQueriesPerMinute={})", maxRows, maxQueriesPerMinute);
    }

    /**
     * Executes a catalog-defined query against the given environment/database.
     * paramValues keys must already have been validated against query.params() by the caller.
     */
    public JsonNode runQuery(Environment environment, int databaseId, QueryDefinition query,
                              Map<String, String> paramValues) throws Exception {
        rateLimiters.get(environment).checkAndRecord();

        String body = buildDatasetPayload(databaseId, query, paramValues);
        log.info("run_query environment={} database={} query={} params={}",
                environment.lowercase(), databaseId, query.name(), paramValues.keySet());

        return post(environment, body);
    }

    /**
     * Executes a raw, already-validated SQL statement (used only by the opt-in file import).
     * Callers are responsible for validating the statement; see FileImportTools.
     */
    public JsonNode executeRaw(Environment environment, int databaseId, String sql) throws Exception {
        rateLimiters.get(environment).checkAndRecord();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("database", databaseId);
        payload.put("type", "native");
        payload.put("native", Map.of("query", sql));
        log.info("execute_raw environment={} database={} sqlLength={}", environment.lowercase(), databaseId, sql.length());
        return post(environment, objectMapper.writeValueAsString(payload));
    }

    private JsonNode post(Environment environment, String body) throws Exception {
        String token = getOrAuthenticate(environment);
        HttpResponse<String> response = postDataset(environment, token, body);
        if (response.statusCode() == 401) {
            log.info("Session expired for {}, re-authenticating", environment.lowercase());
            token = authenticate(environment);
            response = postDataset(environment, token, body);
        }
        if (response.statusCode() >= 400) {
            throw new RuntimeException("Metabase query failed: HTTP " + response.statusCode()
                    + " - " + trimBody(response.body()));
        }
        return objectMapper.readTree(response.body());
    }

    private String buildDatasetPayload(int databaseId, QueryDefinition query, Map<String, String> paramValues)
            throws Exception {
        Map<String, Object> nativePart = new LinkedHashMap<>();
        nativePart.put("query", query.sql());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("database", databaseId);
        payload.put("type", "native");

        if (!query.params().isEmpty()) {
            Map<String, Object> templateTags = new LinkedHashMap<>();
            List<Map<String, Object>> parameters = new ArrayList<>();
            for (QueryParam param : query.params()) {
                String metabaseType = metabaseTagType(param.type());
                templateTags.put(param.name(), Map.of(
                        "id", UUID.randomUUID().toString(),
                        "name", param.name(),
                        "display-name", param.name(),
                        "type", metabaseType));
                parameters.add(Map.of(
                        "type", "category",
                        "target", List.of("variable", List.of("template-tag", param.name())),
                        "value", paramValues.get(param.name())));
            }
            nativePart.put("template-tags", templateTags);
            payload.put("parameters", parameters);
        }

        payload.put("native", nativePart);
        payload.put("constraints", Map.of("max-results", maxRows, "max-results-bare-rows", maxRows));

        return objectMapper.writeValueAsString(payload);
    }

    private String metabaseTagType(String declaredType) {
        if (declaredType == null) return "text";
        return switch (declaredType.toLowerCase(Locale.ROOT)) {
            case "number" -> "number";
            case "date" -> "date";
            default -> "text";
        };
    }

    private String getOrAuthenticate(Environment environment) throws Exception {
        String cached = sessionTokens.get(environment);
        return cached != null ? cached : authenticate(environment);
    }

    private String authenticate(Environment environment) throws Exception {
        record SessionRequest(String username, String password) {
        }
        String baseUrl = baseUrls.get(environment);
        String password = passwords.get(environment);
        String body = objectMapper.writeValueAsString(new SessionRequest(username, password));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/session"))
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new RuntimeException("Metabase authentication failed for " + environment.lowercase()
                    + ": HTTP " + response.statusCode() + " - " + trimBody(response.body()));
        }
        JsonNode json = objectMapper.readTree(response.body());
        String token = json.path("id").asText();
        if (token.isEmpty()) {
            throw new RuntimeException("Metabase authentication for " + environment.lowercase()
                    + " returned no session id");
        }
        sessionTokens.put(environment, token);
        log.info("Authenticated against Metabase {}", environment.lowercase());
        return token;
    }

    private HttpResponse<String> postDataset(Environment environment, String token, String body) throws Exception {
        String baseUrl = baseUrls.get(environment);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/dataset"))
                .timeout(REQUEST_TIMEOUT)
                .header("X-Metabase-Session", token)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String stripTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String trimBody(String body) {
        if (body == null) return "";
        try {
            JsonNode root = objectMapper.readTree(body);
            String msg = root.path("message").asText(root.path("error").asText(""));
            if (!msg.isEmpty()) return msg;
        } catch (Exception ignored) {
        }
        return body.length() > 500 ? body.substring(0, 500) + "..." : body;
    }
}
