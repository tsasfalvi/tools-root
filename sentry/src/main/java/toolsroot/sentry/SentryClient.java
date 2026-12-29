package toolsroot.sentry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Read-only Sentry API client. The class has no method that sends anything but GET,
 * so a token with write scopes still cannot change data through this server.
 */
@Component
public class SentryClient {

    private static final Logger log = LoggerFactory.getLogger(SentryClient.class);
    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final int MAX_LIMIT = 100;

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String baseUrl;
    private final String authHeader;
    private final String configuredOrg;
    private volatile String resolvedOrg;

    public SentryClient(
            @Value("${SENTRY_BASE_URL}") String baseUrl,
            @Value("${SENTRY_TOKEN}") String token,
            @Value("${SENTRY_ORG:}") String org) {
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.authHeader = "Bearer " + token;
        this.configuredOrg = org == null ? "" : org.trim();
        log.info("Initialized Sentry client for {}", this.baseUrl);
    }

    public JsonNode listProjects() throws Exception {
        return get("/api/0/projects/");
    }

    public JsonNode listMonitors(String query) throws Exception {
        String path = "/api/0/organizations/" + org() + "/monitors/";
        return get(withQuery(path, "query", query));
    }

    public JsonNode getMonitor(String monitorSlug) throws Exception {
        return get("/api/0/organizations/" + org() + "/monitors/" + segment(monitorSlug) + "/");
    }

    public JsonNode listCheckIns(String monitorSlug, String environment, int limit) throws Exception {
        String path = "/api/0/organizations/" + org() + "/monitors/" + segment(monitorSlug) + "/checkins/";
        String url = withQuery(path, "environment", environment);
        return get(url + (url.contains("?") ? "&" : "?") + "per_page=" + clamp(limit));
    }

    public JsonNode listIssues(String project, String query, String statsPeriod, int limit) throws Exception {
        String path = "/api/0/projects/" + org() + "/" + segment(project) + "/issues/";
        String url = withQuery(path, "query", query);
        url = url + (url.contains("?") ? "&" : "?") + "limit=" + clamp(limit);
        if (statsPeriod != null && !statsPeriod.isBlank()) {
            url += "&statsPeriod=" + encode(statsPeriod.trim());
        }
        return get(url);
    }

    public JsonNode getLatestEvent(String issueId) throws Exception {
        return get("/api/0/organizations/" + org() + "/issues/" + segment(issueId) + "/events/latest/");
    }

    private String org() throws Exception {
        if (!configuredOrg.isEmpty()) {
            return segment(configuredOrg);
        }
        if (resolvedOrg == null) {
            JsonNode orgs = get("/api/0/organizations/");
            if (!orgs.isArray() || orgs.size() != 1) {
                throw new IllegalStateException("Set SENTRY_ORG: the token sees "
                        + (orgs.isArray() ? orgs.size() : 0) + " organizations, expected exactly 1.");
            }
            resolvedOrg = segment(orgs.get(0).path("slug").asText(""));
        }
        return resolvedOrg;
    }

    private JsonNode get(String pathAndQuery) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + pathAndQuery))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", authHeader)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            String body = response.body() == null ? "" : response.body();
            throw new IllegalStateException("Sentry API returned HTTP " + response.statusCode()
                    + " for " + pathAndQuery.split("\\?")[0] + ": "
                    + body.substring(0, Math.min(body.length(), 300)));
        }
        return objectMapper.readTree(response.body());
    }

    private static String segment(String value) {
        if (value == null || !SAFE_SEGMENT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid identifier: only letters, digits, '.', '_' and '-' are allowed.");
        }
        return value;
    }

    private static String withQuery(String path, String name, String value) {
        if (value == null || value.isBlank()) {
            return path;
        }
        return path + "?" + name + "=" + encode(value.trim());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static int clamp(int limit) {
        return Math.max(1, Math.min(limit <= 0 ? 20 : limit, MAX_LIMIT));
    }
}
