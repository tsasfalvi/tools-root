package toolsroot.opensearch;

import toolsroot.opensearch.model.Environment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thin read-only REST client for OpenSearch using HTTP basic auth. Only the fixed,
 * read-only operations below exist (search, count, mapping, cat indices); callers never
 * supply a raw path or HTTP method, so no write endpoint can be reached.
 */
@Component
public class OpenSearchClient {

    private static final Logger log = LoggerFactory.getLogger(OpenSearchClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<Environment, String> baseUrls;
    private final Map<Environment, String> authHeaders;
    private final Map<Environment, RateLimiter> rateLimiters = new ConcurrentHashMap<>();
    private final int maxHits;

    public OpenSearchClient(
            @Value("${OPENSEARCH_USERNAME}") String username,
            @Value("${OPENSEARCH_INT_BASE_URL}") String intBaseUrl,
            @Value("${OPENSEARCH_INT_PASSWORD}") String intPassword,
            @Value("${OPENSEARCH_PREPROD_BASE_URL}") String preprodBaseUrl,
            @Value("${OPENSEARCH_PREPROD_PASSWORD}") String preprodPassword,
            @Value("${opensearch.max-hits}") int maxHits,
            @Value("${opensearch.max-requests-per-minute}") int maxRequestsPerMinute) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.baseUrls = Map.of(
                Environment.INT, stripTrailingSlash(intBaseUrl),
                Environment.PREPROD, stripTrailingSlash(preprodBaseUrl));
        this.authHeaders = Map.of(
                Environment.INT, basic(username, intPassword),
                Environment.PREPROD, basic(username, preprodPassword));
        this.maxHits = maxHits;
        for (Environment env : Environment.values()) {
            rateLimiters.put(env, new RateLimiter(maxRequestsPerMinute));
        }
        log.info("Initialized OpenSearch client (maxHits={}, maxRequestsPerMinute={})", maxHits, maxRequestsPerMinute);
    }

    public int maxHits() {
        return maxHits;
    }

    /** POST /{index}/_search with the (already validated) query body. */
    public JsonNode search(Environment env, String index, String bodyJson) throws Exception {
        return send(env, "POST", "/" + index + "/_search", bodyJson);
    }

    /** POST /{index}/_count with the (already validated) query body. */
    public JsonNode count(Environment env, String index, String bodyJson) throws Exception {
        return send(env, "POST", "/" + index + "/_count", bodyJson);
    }

    /** GET /{index}/_mapping. */
    public JsonNode mapping(Environment env, String index) throws Exception {
        return send(env, "GET", "/" + index + "/_mapping", null);
    }

    /** GET /_cat/indices/{pattern}?format=json. */
    public JsonNode catIndices(Environment env, String pattern) throws Exception {
        return send(env, "GET", "/_cat/indices/" + pattern + "?format=json&h=index,health,status,docs.count,store.size", null);
    }

    private JsonNode send(Environment env, String method, String path, String body) throws Exception {
        rateLimiters.get(env).checkAndRecord();
        log.info("{} {} environment={}", method, path, env.lowercase());

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrls.get(env) + path))
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", authHeaders.get(env))
                .header("Accept", "application/json");
        if (body != null) {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new RuntimeException("OpenSearch request failed: HTTP " + response.statusCode()
                    + " - " + trimBody(response.body()));
        }
        return objectMapper.readTree(response.body());
    }

    private static String basic(String username, String password) {
        return "Basic " + Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private static String stripTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String trimBody(String body) {
        if (body == null) return "";
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode err = root.path("error");
            String msg = err.isObject() ? err.path("reason").asText("") : err.asText("");
            if (!msg.isEmpty()) return msg;
        } catch (Exception ignored) {
        }
        return body.length() > 500 ? body.substring(0, 500) + "..." : body;
    }
}
