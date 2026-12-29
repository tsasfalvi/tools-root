package toolsroot.mcpcli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Main {

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private Main() {
    }

    public static void main(String[] args) {
        try {
            CliOptions options = CliOptions.parse(args);
            if (options.help()) {
                printUsage();
                return;
            }

            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(options.timeoutMs()))
                    .build();

            StreamableHttpMcpClient client = new StreamableHttpMcpClient(
                    httpClient,
                    options.url(),
                    options.timeoutMs(),
                    options.headers(),
                    JSON
            );

            execute(client, options);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void execute(StreamableHttpMcpClient client, CliOptions options) throws Exception {
        switch (options.command()) {
            case "init" -> {
                JsonNode initResponse = client.initialize(options.protocolVersion());
                print(initResponse, options.pretty());
            }
            case "tools-list" -> {
                ensureInitialized(client, options);
                JsonNode response = client.call("tools/list", JSON.createObjectNode());
                print(response, options.pretty());
            }
            case "tools-call" -> {
                ensureInitialized(client, options);
                ObjectNode params = JSON.createObjectNode();
                params.put("name", options.toolName());
                params.set("arguments", options.params());
                JsonNode response = client.call("tools/call", params);
                if (options.text()) {
                    printText(response, options.pretty());
                } else {
                    print(response, options.pretty());
                }
            }
            case "raw" -> {
                if (!options.skipInit()) {
                    ensureInitialized(client, options);
                }

                JsonNode response;
                if (options.notification()) {
                    client.notify(options.rawMethod(), options.params());
                    response = JSON.createObjectNode().put("status", "notification sent");
                } else {
                    response = client.call(options.rawMethod(), options.params());
                }
                print(response, options.pretty());
            }
            default -> throw new IllegalArgumentException("Unknown command: " + options.command());
        }
    }

    private static void ensureInitialized(StreamableHttpMcpClient client, CliOptions options) throws Exception {
        if (!client.initialized()) {
            client.initialize(options.protocolVersion());
        }
    }

    private static void print(JsonNode node, boolean pretty) throws Exception {
        if (pretty) {
            System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node));
        } else {
            System.out.println(JSON.writeValueAsString(node));
        }
    }

    /** Prints the text items of a tools/call result as plain text; falls back to JSON if there are none. */
    private static void printText(JsonNode response, boolean pretty) throws Exception {
        StringBuilder text = new StringBuilder();
        for (JsonNode item : response.path("result").path("content")) {
            if ("text".equals(item.path("type").asText()) && item.has("text")) {
                if (text.length() > 0) {
                    text.append('\n');
                }
                text.append(item.get("text").asText());
            }
        }
        if (text.length() == 0) {
            print(response, pretty);
            return;
        }
        System.out.println(text);
        if (response.path("result").path("isError").asBoolean(false)) {
            System.exit(1);
        }
    }

    private static void printUsage() {
        System.out.println("""
                mcp-cli - test Streamable HTTP MCP servers without an LLM

                Usage:
                  mcp-cli --url <endpoint> [global options] <command> [command options]

                Commands:
                  init
                      Runs initialize + notifications/initialized and prints the initialize response.

                  tools-list
                      Lists available tools via tools/list.

                  tools-call --name <toolName> [--params-json <json>]
                      Calls one tool via tools/call.

                  raw --method <method> [--params-json <json>] [--notification] [--skip-init]
                      Sends any MCP JSON-RPC method.

                Global options:
                  --url <endpoint>            Required MCP HTTP endpoint (for example http://localhost:8080/mcp)
                  --header "K: V"             Extra header, repeatable
                  --bearer <token>            Adds Authorization: Bearer <token>
                  --protocol-version <value>  initialize.protocolVersion (default: 2025-06-18)
                  --timeout-ms <number>       Connect/request timeout in ms (default: 30000)
                  --compact                   Print JSON in one line (default: pretty)
                  --text                      tools-call: print only the result text (human readable)
                  --help                      Show this help

                Examples:
                  mcp-cli --url http://localhost:8080/mcp tools-list
                  mcp-cli --url http://localhost:8080/mcp tools-call --name get_last_logged_day
                  mcp-cli --url http://localhost:8080/mcp raw --method resources/list
                """);
    }

    private record CliOptions(
            boolean help,
            URI url,
            Map<String, String> headers,
            String protocolVersion,
            int timeoutMs,
            boolean pretty,
            boolean text,
            String command,
            String toolName,
            String rawMethod,
            JsonNode params,
            boolean notification,
            boolean skipInit
    ) {
        static CliOptions parse(String[] args) throws Exception {
            if (args.length == 0) {
                return new CliOptions(true, null, Map.of(), "2025-06-18", 30000, true, false,
                        "", null, null, JSON.createObjectNode(), false, false);
            }

            URI url = null;
            Map<String, String> headers = new LinkedHashMap<>();
            String protocolVersion = "2025-06-18";
            int timeoutMs = 30000;
            boolean pretty = true;
            boolean text = false;
            int i = 0;

            while (i < args.length && args[i].startsWith("--")) {
                String flag = args[i];
                switch (flag) {
                    case "--help" -> {
                        return new CliOptions(true, null, Map.of(), protocolVersion, timeoutMs, pretty, text,
                                "", null, null, JSON.createObjectNode(), false, false);
                    }
                    case "--url" -> {
                        i++;
                        url = URI.create(requireArg(flag, i, args));
                    }
                    case "--header" -> {
                        i++;
                        String value = requireArg(flag, i, args);
                        int split = value.indexOf(':');
                        if (split < 1) {
                            throw new IllegalArgumentException("Invalid --header format. Use 'Name: Value'.");
                        }
                        String name = value.substring(0, split).trim();
                        String headerValue = value.substring(split + 1).trim();
                        headers.put(name, headerValue);
                    }
                    case "--bearer" -> {
                        i++;
                        headers.put("Authorization", "Bearer " + requireArg(flag, i, args));
                    }
                    case "--protocol-version" -> {
                        i++;
                        protocolVersion = requireArg(flag, i, args);
                    }
                    case "--timeout-ms" -> {
                        i++;
                        timeoutMs = Integer.parseInt(requireArg(flag, i, args));
                    }
                    case "--compact" -> pretty = false;
                    case "--text" -> text = true;
                    default -> throw new IllegalArgumentException("Unknown global option: " + flag);
                }
                i++;
            }

            if (i >= args.length) {
                throw new IllegalArgumentException("Command is required. Use --help for usage.");
            }

            String command = args[i++];
            String toolName = null;
            String rawMethod = null;
            JsonNode params = JSON.createObjectNode();
            boolean notification = false;
            boolean skipInit = false;

            List<String> rest = new ArrayList<>();
            while (i < args.length) {
                rest.add(args[i++]);
            }

            for (int j = 0; j < rest.size(); j++) {
                String flag = rest.get(j);
                switch (flag) {
                    case "--name" -> {
                        j++;
                        if (j >= rest.size()) {
                            throw new IllegalArgumentException("--name requires a value");
                        }
                        toolName = rest.get(j);
                    }
                    case "--method" -> {
                        j++;
                        if (j >= rest.size()) {
                            throw new IllegalArgumentException("--method requires a value");
                        }
                        rawMethod = rest.get(j);
                    }
                    case "--params-json" -> {
                        j++;
                        if (j >= rest.size()) {
                            throw new IllegalArgumentException("--params-json requires a value");
                        }
                        JsonNode parsed = JSON.readTree(rest.get(j));
                        if (!parsed.isObject()) {
                            throw new IllegalArgumentException("--params-json must be a JSON object");
                        }
                        params = parsed;
                    }
                    case "--notification" -> notification = true;
                    case "--skip-init" -> skipInit = true;
                    default -> throw new IllegalArgumentException("Unknown command option: " + flag);
                }
            }

            if (url == null) {
                throw new IllegalArgumentException("--url is required");
            }
            if ("tools-call".equals(command) && (toolName == null || toolName.isBlank())) {
                throw new IllegalArgumentException("tools-call requires --name <toolName>");
            }
            if ("raw".equals(command) && (rawMethod == null || rawMethod.isBlank())) {
                throw new IllegalArgumentException("raw requires --method <method>");
            }

            return new CliOptions(false, url, Map.copyOf(headers), protocolVersion, timeoutMs, pretty, text,
                    command, toolName, rawMethod, params, notification, skipInit);
        }

        private static String requireArg(String flag, int index, String[] args) {
            if (index >= args.length) {
                throw new IllegalArgumentException(flag + " requires a value");
            }
            return args[index];
        }
    }
}

