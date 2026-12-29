package com.tsasfalvi.tools.ado;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

/**
 * Small JSON-over-HTTP helper shared by {@link AdoClient} and {@link TimeLogClient}.
 * Handles request building, timing/logging, {@code >= 400} error handling and JSON parsing
 * so each API client only has to supply its base URL, auth header(s) and request bodies.
 */
class JsonHttpClient {

    private static final Logger log = LoggerFactory.getLogger(JsonHttpClient.class);

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String apiName;
    private final Map<String, String> defaultHeaders;

    /**
     * @param apiName        label used in logs and error messages (e.g. "ADO API")
     * @param defaultHeaders headers added to every request, typically authentication
     */
    JsonHttpClient(String apiName, Map<String, String> defaultHeaders) {
        this.apiName = apiName;
        this.defaultHeaders = Map.copyOf(defaultHeaders);
    }

    JsonNode get(String url) throws Exception {
        log.info("GET {}", url);
        long start = System.currentTimeMillis();
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Accept", "application/json")
                .GET();
        defaultHeaders.forEach(builder::header);

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        log.info("GET completed: HTTP {} in {}ms", response.statusCode(), System.currentTimeMillis() - start);
        return handle("GET", response);
    }

    JsonNode post(String url, String body, String contentType) throws Exception {
        log.info("POST {}", url);
        log.debug("POST body: {}", body);
        long start = System.currentTimeMillis();
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", contentType)
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        defaultHeaders.forEach(builder::header);

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        log.info("POST completed: HTTP {} in {}ms", response.statusCode(), System.currentTimeMillis() - start);
        return handle("POST", response);
    }

    JsonNode patch(String url, String body, String contentType) throws Exception {
        log.info("PATCH {}", url);
        log.debug("PATCH body: {}", body);
        long start = System.currentTimeMillis();
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", contentType)
                .header("Accept", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body));
        defaultHeaders.forEach(builder::header);

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        log.info("PATCH completed: HTTP {} in {}ms", response.statusCode(), System.currentTimeMillis() - start);
        return handle("PATCH", response);
    }

    private JsonNode handle(String method, HttpResponse<String> response) throws Exception {
        if (response.statusCode() >= 400) {
            log.error("{} failed: HTTP {} - {}", method, response.statusCode(), response.body());
            throw new RuntimeException(apiName + " returned HTTP " + response.statusCode() + ": " + response.body());
        }
        return objectMapper.readTree(response.body());
    }
}
