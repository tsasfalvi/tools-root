package toolsroot.anonymizer.strategy.har;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import toolsroot.anonymizer.strategy.AnonymizationStrategy;

/**
 * Anonymizes HAR (HTTP Archive) exports from browser dev tools: strips credentials, cookies and PII,
 * drops static-asset entries and trims large bodies. See {@link HarAnonymizer} for the rules.
 */
public class HarStrategy implements AnonymizationStrategy {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String name() {
        return "Har";
    }

    @Override
    public boolean matches(String filename) {
        String lower = filename.toLowerCase();
        return lower.endsWith(".har") || lower.endsWith(".har.txt") || lower.endsWith(".har.json");
    }

    @Override
    public String anonymize(String content) throws Exception {
        JsonNode root = MAPPER.readTree(content);
        if (root == null || !root.isObject() || !root.path("log").isObject()) {
            throw new IllegalArgumentException("Not a HAR file: missing top-level 'log' object");
        }
        new HarAnonymizer().anonymize((ObjectNode) root);
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root);
    }
}
