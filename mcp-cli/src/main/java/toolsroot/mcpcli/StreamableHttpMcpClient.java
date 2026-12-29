package toolsroot.mcpcli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class StreamableHttpMcpClient {

    private static final String SESSION_HEADER = "Mcp-Session-Id";

    private final HttpClient httpClient;
    private final URI endpoint;
    private final int timeoutMs;
    private final Map<String, String> extraHeaders;
    private final ObjectMapper objectMapper;
    private long nextId = 1L;
    private String sessionId;
    private boolean initialized;

    StreamableHttpMcpClient(
            HttpClient httpClient,
            URI endpoint,
            int timeoutMs,
            Map<String, String> extraHeaders,
            ObjectMapper objectMapper
    ) {
        this.httpClient = httpClient;
        this.endpoint = endpoint;
        this.timeoutMs = timeoutMs;
        this.extraHeaders = extraHeaders;
        this.objectMapper = objectMapper;
    }

    boolean initialized() {
        return initialized;
    }

    JsonNode initialize(String protocolVersion) throws Exception {
        ObjectNode params = objectMapper.createObjectNode();
        params.put("protocolVersion", protocolVersion);
        params.set("capabilities", objectMapper.createObjectNode());

        ObjectNode clientInfo = objectMapper.createObjectNode();
        clientInfo.put("name", "tools-root-mcp-cli");
        clientInfo.put("version", "0.1.0");
        params.set("clientInfo", clientInfo);

        JsonNode response = sendRpc("initialize", params, true);
        notify("notifications/initialized", objectMapper.createObjectNode());
        initialized = true;
        return response;
    }

    JsonNode call(String method, JsonNode params) throws Exception {
        return sendRpc(method, params, true);
    }

    void notify(String method, JsonNode params) throws Exception {
        sendRpc(method, params, false);
    }

    private JsonNode sendRpc(String method, JsonNode params, boolean expectResponse) throws Exception {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("jsonrpc", "2.0");
        Long id = null;
        if (expectResponse) {
            id = nextId++;
            request.put("id", id);
        }
        request.put("method", method);
        request.set("params", params == null ? objectMapper.createObjectNode() : params);

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(endpoint)
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(request), StandardCharsets.UTF_8));

        extraHeaders.forEach(builder::header);
        if (sessionId != null && !sessionId.isBlank()) {
            builder.header(SESSION_HEADER, sessionId);
        }

        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        updateSessionId(response.headers());

        if (response.statusCode() >= 400) {
            throw new IOException("HTTP " + response.statusCode() + " from MCP server: " + response.body());
        }

        if (!expectResponse) {
            return JsonNodeFactory.instance.objectNode();
        }

        String contentType = response.headers()
                .firstValue("Content-Type")
                .orElse("application/json")
                .toLowerCase(Locale.ROOT);

        JsonNode rpcResponse;
        if (contentType.contains("text/event-stream")) {
            rpcResponse = parseSseResponse(response.body(), id);
        } else {
            rpcResponse = parseJsonRpcPayload(response.body(), id);
        }

        JsonNode error = rpcResponse.get("error");
        if (error != null && !error.isNull()) {
            throw new IOException("MCP error: " + error.toString());
        }
        return rpcResponse;
    }

    private void updateSessionId(HttpHeaders headers) {
        String found = headers.map().entrySet().stream()
                .filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(SESSION_HEADER))
                .map(Map.Entry::getValue)
                .filter(v -> !v.isEmpty())
                .map(v -> v.get(0))
                .findFirst()
                .orElse(null);

        if (found != null && !found.isBlank()) {
            this.sessionId = found;
        }
    }

    private JsonNode parseJsonRpcPayload(String body, Long expectedId) throws Exception {
        if (body == null || body.isBlank()) {
            throw new IOException("MCP server returned empty response body");
        }

        JsonNode node = objectMapper.readTree(body);
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (matchesId(item, expectedId)) {
                    return item;
                }
            }
            throw new IOException("Did not find response with id=" + expectedId + " in JSON-RPC batch response");
        }

        if (!matchesId(node, expectedId)) {
            throw new IOException("Unexpected JSON-RPC id in response: " + node.path("id").asText());
        }

        return node;
    }

    JsonNode parseSseResponse(String sseBody, Long expectedId) throws Exception {
        List<String> dataLines = new ArrayList<>();
        String[] lines = sseBody.split("\\r?\\n", -1);

        for (String line : lines) {
            if (line.isEmpty()) {
                JsonNode maybe = tryParseSseEvent(dataLines, expectedId);
                if (maybe != null) {
                    return maybe;
                }
                dataLines.clear();
                continue;
            }
            if (line.startsWith(":")) {
                continue;
            }
            if (line.startsWith("data:")) {
                dataLines.add(line.substring(5).stripLeading());
            }
        }

        JsonNode maybe = tryParseSseEvent(dataLines, expectedId);
        if (maybe != null) {
            return maybe;
        }

        throw new IOException("No matching JSON-RPC response found in SSE stream");
    }

    private JsonNode tryParseSseEvent(List<String> dataLines, Long expectedId) throws Exception {
        if (dataLines.isEmpty()) {
            return null;
        }

        String payload = String.join("\n", dataLines).trim();
        if (payload.isEmpty() || "[DONE]".equals(payload)) {
            return null;
        }

        JsonNode node = objectMapper.readTree(payload);
        return matchesId(node, expectedId) ? node : null;
    }

    private boolean matchesId(JsonNode node, Long expectedId) {
        if (expectedId == null) {
            return true;
        }
        JsonNode idNode = node.get("id");
        return idNode != null && idNode.canConvertToLong() && idNode.longValue() == expectedId;
    }
}

