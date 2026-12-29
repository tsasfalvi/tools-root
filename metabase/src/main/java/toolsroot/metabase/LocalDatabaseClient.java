package toolsroot.metabase;

import toolsroot.metabase.model.LocalDatabase;
import toolsroot.metabase.model.QueryDefinition;
import toolsroot.metabase.model.QueryParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs catalog queries directly over JDBC against the Docker databases on this machine
 * (environment {@code local}). If the database port is closed, it starts the compose service
 * first, the same way the scripts in {@code scripts/services/} do:
 * {@code cd <repo> && docker compose up -d --wait <service>}.
 *
 * <p>Like {@link MetabaseClient}, it only runs SQL that comes from the {@link QueryCatalog}.
 * The result has the Metabase {@code /api/dataset} shape, so {@link MetabaseTools} formats both alike.
 */
@Component
public class LocalDatabaseClient {

    private static final Logger log = LoggerFactory.getLogger(LocalDatabaseClient.class);
    private static final Pattern TEMPLATE_TAG = Pattern.compile("\\{\\{\\s*(\\w+)\\s*}}");
    private static final int QUERY_TIMEOUT_SECONDS = 30;
    private static final int PORT_CHECK_TIMEOUT_MS = 1_000;
    private static final int COMPOSE_TIMEOUT_SECONDS = 180;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final int maxRows;

    public LocalDatabaseClient(@Value("${metabase.max-rows}") int maxRows) {
        this.maxRows = maxRows;
    }

    public JsonNode runQuery(LocalDatabase database, QueryDefinition query, Map<String, String> paramValues)
            throws Exception {
        if (query.sql().contains("[[")) {
            throw new IllegalArgumentException("Query '" + query.name()
                    + "' uses Metabase optional clauses ([[ ]]), which local JDBC does not support");
        }
        ensureDatabaseUp(database);

        List<String> paramOrder = new ArrayList<>();
        Matcher matcher = TEMPLATE_TAG.matcher(query.sql());
        String jdbcSql = matcher.replaceAll(m -> {
            paramOrder.add(m.group(1));
            return "?";
        });
        boolean postgres = database.jdbcUrl().startsWith("jdbc:postgresql:");
        log.info("run_query environment=local url={} query={} params={}",
                database.jdbcUrl(), query.name(), paramValues.keySet());

        try (Connection connection = DriverManager.getConnection(
                database.jdbcUrl(), database.username(), database.password())) {
            connection.setReadOnly(true);
            try (PreparedStatement statement = connection.prepareStatement(jdbcSql)) {
                statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
                statement.setMaxRows(maxRows);
                for (int i = 0; i < paramOrder.size(); i++) {
                    QueryParam param = query.param(paramOrder.get(i));
                    bind(statement, i + 1, param, paramValues.get(paramOrder.get(i)), postgres);
                }
                try (ResultSet resultSet = statement.executeQuery()) {
                    return toDatasetJson(resultSet);
                }
            }
        }
    }

    private void bind(PreparedStatement statement, int index, QueryParam param, String value, boolean postgres)
            throws SQLException {
        String type = param == null || param.type() == null ? "string" : param.type().toLowerCase();
        switch (type) {
            case "number" -> statement.setBigDecimal(index, new BigDecimal(value));
            case "date" -> statement.setObject(index, LocalDate.parse(value));
            // Types.OTHER lets PostgreSQL infer the column type, as Metabase's text tags do.
            default -> {
                if (postgres) {
                    statement.setObject(index, value, Types.OTHER);
                } else {
                    statement.setString(index, value);
                }
            }
        }
    }

    private JsonNode toDatasetJson(ResultSet resultSet) throws SQLException {
        ResultSetMetaData meta = resultSet.getMetaData();
        int columnCount = meta.getColumnCount();
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode data = root.putObject("data");
        ArrayNode cols = data.putArray("cols");
        for (int c = 1; c <= columnCount; c++) {
            ObjectNode col = cols.addObject();
            col.put("name", meta.getColumnLabel(c));
            col.put("display_name", meta.getColumnLabel(c));
        }
        ArrayNode rows = data.putArray("rows");
        while (resultSet.next()) {
            ArrayNode row = rows.addArray();
            for (int c = 1; c <= columnCount; c++) {
                Object value = resultSet.getObject(c);
                if (value == null) {
                    row.addNull();
                } else {
                    row.add(String.valueOf(value));
                }
            }
        }
        return root;
    }

    private void ensureDatabaseUp(LocalDatabase database) throws Exception {
        URI uri = URI.create(database.jdbcUrl().substring("jdbc:".length()));
        String host = uri.getHost();
        int port = uri.getPort();
        if (host == null || port < 0) {
            throw new IllegalArgumentException("jdbcUrl needs a host and a port: " + database.jdbcUrl());
        }
        if (portOpen(host, port)) {
            return;
        }
        Path composeDir = Path.of(database.composeDir());
        if (!Files.isDirectory(composeDir)) {
            throw new IllegalStateException("Local database " + host + ":" + port + " is down and composeDir "
                    + composeDir + " does not exist");
        }
        log.info("Local database {}:{} is down, starting compose service '{}' in {}",
                host, port, database.composeService(), composeDir);
        Process process = new ProcessBuilder("docker", "compose", "up", "-d", "--wait", database.composeService())
                .directory(composeDir.toFile())
                .redirectErrorStream(true)
                .start();
        // Read before waiting, so a full output pipe cannot block the process.
        String output = new String(process.getInputStream().readAllBytes());
        if (!process.waitFor(COMPOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("docker compose up timed out after " + COMPOSE_TIMEOUT_SECONDS + "s");
        }
        if (process.exitValue() != 0) {
            throw new IOException("docker compose up -d --wait " + database.composeService()
                    + " failed (exit " + process.exitValue() + "): " + output.strip());
        }
    }

    private boolean portOpen(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), PORT_CHECK_TIMEOUT_MS);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
