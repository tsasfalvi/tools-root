package toolsroot.mcpcli;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StreamableHttpMcpClientTest {

    @Test
    void parseSseResponseReturnsMatchingRpcMessage() throws Exception {
        StreamableHttpMcpClient client = new StreamableHttpMcpClient(
                HttpClient.newHttpClient(),
                URI.create("http://localhost:1/mcp"),
                1000,
                Map.of(),
                new ObjectMapper()
        );

        String sse = """
                event: message
                data: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"ok\":true}}

                """;

        assertThat(client.parseSseResponse(sse, 1L).path("result").path("ok").asBoolean()).isTrue();
    }
}

