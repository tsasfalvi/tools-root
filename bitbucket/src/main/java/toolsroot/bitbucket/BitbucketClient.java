package toolsroot.bitbucket;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Component
public class BitbucketClient {

    private static final Logger log = LoggerFactory.getLogger(BitbucketClient.class);
    private static final String BASE_URL = "https://api.bitbucket.org/2.0";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String workspace;
    private final String authHeader;

    public BitbucketClient(
            @Value("${BITBUCKET_WORKSPACE}") String workspace,
            @Value("${BITBUCKET_EMAIL}") String email,
            @Value("${BITBUCKET_API_TOKEN}") String apiToken) {
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.objectMapper = new ObjectMapper();
        this.workspace = workspace;
        String credentials = email + ":" + apiToken;
        this.authHeader = "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
        log.info("Initialized Bitbucket client for workspace '{}'", workspace);
    }

    public JsonNode getPullRequest(String repoSlug, int pullRequestId) throws Exception {
        String url = pullRequestUrl(repoSlug, pullRequestId);
        return objectMapper.readTree(executeGet(url, "application/json"));
    }

    public JsonNode listPullRequests(String repoSlug, String state, String query) throws Exception {
        StringBuilder url = new StringBuilder(pullRequestsUrl(repoSlug)).append("?pagelen=50");
        if (state != null && !state.isBlank()) {
            url.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
        }
        if (query != null && !query.isBlank()) {
            url.append("&q=").append(URLEncoder.encode(query, StandardCharsets.UTF_8));
        }
        return objectMapper.readTree(executeGet(url.toString(), "application/json"));
    }

    public JsonNode listPullRequestsByUser(String selectedUser, String state) throws Exception {
        StringBuilder url = new StringBuilder(BASE_URL)
                .append("/pullrequests/")
                .append(encodePathSegment(selectedUser))
                .append("?pagelen=50");
        if (state != null && !state.isBlank()) {
            url.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
        }
        return objectMapper.readTree(executeGet(url.toString(), "application/json"));
    }

    public String getPullRequestFileDiff(String repoSlug, int pullRequestId, String path) throws Exception {
        String url = pullRequestUrl(repoSlug, pullRequestId) + "/diff"
                + "?path=" + URLEncoder.encode(path, StandardCharsets.UTF_8);
        return executeGet(url, "text/plain");
    }

    public JsonNode getPullRequestDiffstat(String repoSlug, int pullRequestId) throws Exception {
        String url = pullRequestUrl(repoSlug, pullRequestId) + "/diffstat?pagelen=500";
        return objectMapper.readTree(executeGet(url, "application/json"));
    }

    public JsonNode getPullRequestComments(String repoSlug, int pullRequestId) throws Exception {
        String url = pullRequestUrl(repoSlug, pullRequestId) + "/comments?pagelen=100";
        return objectMapper.readTree(executeGet(url, "application/json"));
    }

    public JsonNode addPullRequestComment(String repoSlug, int pullRequestId, String text) throws Exception {
        if (text == null) throw new IllegalArgumentException("text is required");
        String url = pullRequestUrl(repoSlug, pullRequestId) + "/comments";
        String body = objectMapper.writeValueAsString(
                java.util.Map.of("content", java.util.Map.of("raw", text)));
        return objectMapper.readTree(executePost(url, body));
    }

    public JsonNode addPullRequestInlineComment(String repoSlug, int pullRequestId,
                                                String path, int line, String text) throws Exception {
        if (text == null) throw new IllegalArgumentException("text is required");
        String url = pullRequestUrl(repoSlug, pullRequestId) + "/comments";
        String body = objectMapper.writeValueAsString(java.util.Map.of(
                "content", java.util.Map.of("raw", text),
                "inline", java.util.Map.of("path", path, "to", line)));
        return objectMapper.readTree(executePost(url, body));
    }

    private String pullRequestsUrl(String repoSlug) {
        return BASE_URL
                + "/repositories/" + encodePathSegment(workspace)
                + "/" + encodePathSegment(repoSlug)
                + "/pullrequests";
    }

    private String pullRequestUrl(String repoSlug, int pullRequestId) {
        return BASE_URL
                + "/repositories/" + encodePathSegment(workspace)
                + "/" + encodePathSegment(repoSlug)
                + "/pullrequests/" + pullRequestId;
    }

    private static String encodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String executeGet(String url, String accept) throws Exception {
        log.info("GET {}", url);
        long start = System.currentTimeMillis();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", authHeader)
                .header("Accept", accept)
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        long elapsed = System.currentTimeMillis() - start;
        log.info("GET completed: HTTP {} in {}ms", response.statusCode(), elapsed);

        if (response.statusCode() >= 400) {
            log.error("GET failed: HTTP {} - {}", response.statusCode(), response.body());
            throw new RuntimeException("Bitbucket API returned HTTP " + response.statusCode()
                    + ": " + trimBody(response.body()));
        }
        if (response.statusCode() >= 300) {
            String location = response.headers().firstValue("Location").orElse("(none)");
            log.warn("GET returned unfollowed redirect HTTP {} -> Location={}", response.statusCode(), location);
            throw new RuntimeException("Bitbucket API returned unfollowed redirect HTTP "
                    + response.statusCode() + " -> " + location);
        }

        return response.body();
    }

    private String executePost(String url, String body) throws Exception {
        log.info("POST {}", url);
        log.debug("POST body: {}", body);
        long start = System.currentTimeMillis();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", authHeader)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        long elapsed = System.currentTimeMillis() - start;
        log.info("POST completed: HTTP {} in {}ms", response.statusCode(), elapsed);

        if (response.statusCode() >= 400) {
            log.error("POST failed: HTTP {} - {}", response.statusCode(), response.body());
            throw new RuntimeException("Bitbucket API returned HTTP " + response.statusCode()
                    + ": " + trimBody(response.body()));
        }

        return response.body();
    }

    private String trimBody(String body) {
        if (body == null) return "";
        try {
            JsonNode root = objectMapper.readTree(body);
            String msg = root.path("error").path("message").asText("");
            if (!msg.isEmpty()) return msg;
        } catch (Exception ignored) {
        }
        return body.length() > 500 ? body.substring(0, 500) + "..." : body;
    }
}
