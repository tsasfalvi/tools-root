package toolsroot.anonymizer.strategy.har;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HarStrategyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final HarStrategy strategy = new HarStrategy();

    private static final String HAR = """
            {"log":{"version":"1.2","creator":{"name":"WebInspector","version":"537.36"},
              "pages":[{"id":"page_1","title":"https://shop.example.com/p/1?token=abc123&term=BOX"}],
              "entries":[
                {"_resourceType":"fetch","_initiator":{"type":"script"},"serverIPAddress":"[2600:9000:211a:c00:0:ee49:ae40:93a1]",
                 "request":{"method":"POST","url":"https://shop.example.com/api/login?sentry_key=788bffc14fc8409ba67596ca850e0bf1&lang=en&email=jane%40corp.com",
                   "headers":[
                     {"name":"Authorization","value":"Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjMifQ.c2lnbmF0dXJl"},
                     {"name":"Cookie","value":"JSESSIONID=SECRET1; theme=dark"},
                     {"name":"X-Forwarded-For","value":"203.0.113.7, 10.0.0.1"},
                     {"name":"Referer","value":"https://shop.example.com/cart?sessionId=XYZ&x=1"},
                     {"name":"User-Agent","value":"Mozilla/5.0 Chrome/157.0.0.0"}],
                   "queryString":[{"name":"sentry_key","value":"788bffc14fc8409ba67596ca850e0bf1"},{"name":"lang","value":"en"}],
                   "cookies":[{"name":"JSESSIONID","value":"SECRET1"}],
                   "postData":{"mimeType":"application/json","text":"{\\"email\\":\\"jane@corp.com\\",\\"password\\":\\"hunter2\\",\\"firstName\\":\\"Jane\\",\\"productCode\\":\\"DPADW229B\\",\\"address\\":{\\"street\\":\\"Main St\\",\\"city\\":\\"Leeds\\"},\\"note\\":\\"mail bob@corp.com\\"}"}},
                 "response":{"status":200,"headers":[{"name":"Set-Cookie","value":"sid=SECRET2; Path=/; HttpOnly"}],
                   "cookies":[{"name":"sid","value":"SECRET2"}],
                   "content":{"mimeType":"application/json","text":"{\\"customerNumber\\":\\"4711\\",\\"accessToken\\":\\"tok\\",\\"items\\":[{\\"name\\":\\"Box\\",\\"price\\":3}],\\"ip\\":\\"203.0.113.7\\"}"}}},
                {"_resourceType":"script","request":{"method":"GET","url":"https://cdn.example.com/a.js","headers":[]},
                 "response":{"status":200,"headers":[],"content":{"mimeType":"application/javascript"}}},
                {"_resourceType":"image","request":{"method":"GET","url":"https://cdn.example.com/a.png","headers":[]},
                 "response":{"status":200,"headers":[],"content":{"mimeType":"image/png"}}},
                {"_resourceType":"fetch","request":{"method":"POST","url":"https://shop.example.com/sentry/envelope","headers":[],
                   "postData":{"mimeType":"text/plain;charset=UTF-8","text":"{\\"event_id\\":\\"80fb\\",\\"trace\\":{\\"public_key\\":\\"788bffc1\\"}}\\n{\\"type\\":\\"event\\"}\\n{\\"user\\":{\\"email\\":\\"jane@corp.com\\",\\"ip_address\\":\\"198.51.100.4\\"}}"}},
                 "response":{"status":200,"headers":[],"content":{"mimeType":"text/html",
                   "text":"<meta name=\\"csrf-token\\" content=\\"CSRF1\\"><input type=\\"hidden\\" name=\\"CSRFToken\\" value=\\"CSRF2\\"><script>var s={\\"email\\":\\"jane@corp.com\\",\\"lastName\\":\\"Doe\\"}</script>"}}},
                {"_resourceType":"document","request":{"method":"POST","url":"https://shop.example.com/form","headers":[],
                   "postData":{"mimeType":"application/x-www-form-urlencoded","text":"user=a&password=pw&phone=%2B4412345&q=box",
                     "params":[{"name":"password","value":"pw"},{"name":"q","value":"box"}]}},
                 "response":{"status":200,"headers":[],"content":{"mimeType":"text/html","encoding":"base64","text":"AAAA"}}}
              ]}}
            """;

    private String run() throws Exception {
        return strategy.anonymize(HAR);
    }

    @Test
    void matchesHarFileNames() {
        assertThat(strategy.matches("export.har")).isTrue();
        assertThat(strategy.matches("export.HAR.txt")).isTrue();
        assertThat(strategy.matches("order.xml")).isFalse();
    }

    @Test
    void rejectsNonHar() {
        assertThatThrownBy(() -> strategy.anonymize("{\"foo\":1}")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void secretsAndPiiAreGoneFromTheOutput() throws Exception {
        String out = run();
        assertThat(out).doesNotContain(
                "SECRET1", "SECRET2", "hunter2", "jane", "corp.com", "788bffc14fc8409ba67596ca850e0bf1",
                "eyJhbGci", "203.0.113.7", "198.51.100.4", "10.0.0.1", "2600:9000", "XYZ", "abc123",
                "CSRF1", "CSRF2", "Doe", "Main St", "Leeds", "bob@", "4711", "tok\"", "+4412345", "%2B4412345");
    }

    @Test
    void usefulDebuggingInfoSurvives() throws Exception {
        JsonNode log = MAPPER.readTree(run()).get("log");
        String out = log.toString();
        assertThat(out).contains("shop.example.com/api/login", "lang=en", "DPADW229B", "theme=[REDACTED]", "HttpOnly",
                "Path=/", "term=BOX", "Chrome/157.0.0.0", "\"status\":200", "q=box", "Box");
        assertThat(log.get("entries").get(0).has("_initiator")).isFalse();
    }

    @Test
    void staticAssetsAreDroppedAndCounted() throws Exception {
        JsonNode log = MAPPER.readTree(run()).get("log");
        assertThat(log.get("entries")).hasSize(3);
        assertThat(log.get("comment").asText()).contains("2 static-asset entries dropped");
    }

    @Test
    void sameValueGetsSamePseudonym() throws Exception {
        String out = run();
        // jane@corp.com appears in the URL (encoded), JSON bodies and the Sentry envelope: one pseudonym;
        // bob@corp.com is the only other address
        assertThat(out.split("email-1@example.invalid", -1).length - 1).isGreaterThanOrEqualTo(4);
        assertThat(out).contains("email-2@example.invalid").doesNotContain("email-3@example.invalid");
        // 203.0.113.7 appears in X-Forwarded-For and in the response body ("ip" key)
        assertThat(out.split("\"ip-2, ip-3\"", -1).length - 1).isEqualTo(1);
        assertThat(out).contains("\\\"ip\\\":\\\"ip-2\\\"");
    }

    @Test
    void headersAndBodiesAreRedactedByKind() throws Exception {
        JsonNode entry = MAPPER.readTree(run()).get("log").get("entries").get(0);
        JsonNode headers = entry.get("request").get("headers");
        assertThat(headers.get(0).get("value").asText()).isEqualTo("[REDACTED]");
        assertThat(headers.get(1).get("value").asText()).isEqualTo("JSESSIONID=[REDACTED]; theme=[REDACTED]");
        assertThat(entry.get("request").get("cookies").get(0).get("value").asText()).isEqualTo("[REDACTED]");
        assertThat(entry.get("response").get("headers").get(0).get("value").asText())
                .isEqualTo("sid=[REDACTED]; Path=/; HttpOnly");

        JsonNode body = MAPPER.readTree(entry.get("request").get("postData").get("text").asText());
        assertThat(body.get("password").asText()).isEqualTo("[REDACTED]");
        assertThat(body.get("productCode").asText()).isEqualTo("DPADW229B");
    }

    @Test
    void base64BodiesAreOmittedAndLargeBodiesTruncated() throws Exception {
        JsonNode form = MAPPER.readTree(run()).get("log").get("entries").get(2);
        assertThat(form.get("response").get("content").get("text").asText()).startsWith("[base64 body omitted");
        assertThat(form.get("response").get("content").has("encoding")).isFalse();

        String big = "x".repeat(HarAnonymizer.TEXT_BODY_LIMIT + 50);
        String har = "{\"log\":{\"entries\":[{\"request\":{\"method\":\"GET\",\"url\":\"https://a.b/\",\"headers\":[]},"
                + "\"response\":{\"status\":200,\"headers\":[],\"content\":{\"mimeType\":\"text/html\",\"text\":\"" + big + "\"}}}]}}";
        String out = strategy.anonymize(har);
        assertThat(out).contains("[truncated 50 chars]");
    }
}
