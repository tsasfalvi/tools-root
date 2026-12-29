package toolsroot.opensearch;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.regex.Pattern;

/** Validates caller-supplied index names and query bodies before anything is sent. */
final class RequestValidator {

    // Index names / patterns: letters, digits, '.', '_', '-', '*', ',' ; must not start with '_' or '.'-only paths.
    private static final Pattern INDEX = Pattern.compile("[A-Za-z0-9*][A-Za-z0-9_.*,-]*");

    private RequestValidator() {
    }

    static String index(String index) {
        if (index == null || index.isBlank()) {
            throw new IllegalArgumentException("index is required");
        }
        String trimmed = index.trim();
        if (!INDEX.matcher(trimmed).matches() || trimmed.contains("..")) {
            throw new IllegalArgumentException("Invalid index name/pattern '" + index
                    + "' (allowed: letters, digits, . _ - * ,)");
        }
        return trimmed;
    }

    /**
     * Parses the body as a JSON object (blank => match_all), and for search caps "size" at maxHits
     * (injecting it when absent). "scroll"/"pit" style deep paging is not exposed.
     */
    static String searchBody(ObjectMapper mapper, String bodyJson, int maxHits) throws Exception {
        ObjectNode body = objectBody(mapper, bodyJson);
        int size = body.has("size") ? body.path("size").asInt(maxHits) : Math.min(10, maxHits);
        body.put("size", Math.max(0, Math.min(size, maxHits)));
        if (body.path("from").asInt(0) < 0) {
            throw new IllegalArgumentException("from must be >= 0");
        }
        return mapper.writeValueAsString(body);
    }

    static String countBody(ObjectMapper mapper, String bodyJson) throws Exception {
        ObjectNode body = objectBody(mapper, bodyJson);
        return mapper.writeValueAsString(body);
    }

    private static ObjectNode objectBody(ObjectMapper mapper, String bodyJson) throws Exception {
        if (bodyJson == null || bodyJson.isBlank()) {
            return mapper.createObjectNode();
        }
        JsonNode node = mapper.readTree(bodyJson);
        if (!node.isObject()) {
            throw new IllegalArgumentException("body must be a JSON object, e.g. {\"query\": {\"match_all\": {}}}");
        }
        return (ObjectNode) node;
    }
}
