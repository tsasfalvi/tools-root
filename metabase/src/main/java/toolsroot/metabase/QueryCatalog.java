package toolsroot.metabase;

import toolsroot.metabase.model.Environment;
import toolsroot.metabase.model.QueryDefinition;
import toolsroot.metabase.model.QueryParam;
import toolsroot.metabase.model.ServiceConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loads and validates the named-query catalog. Every catalog entry must be a single
 * read-only SELECT/WITH statement — this is the safety boundary that lets the MCP
 * tools run "named queries" without ever accepting ad-hoc SQL from a caller.
 */
@Component
public class QueryCatalog {

    private static final Logger log = LoggerFactory.getLogger(QueryCatalog.class);

    private final Map<String, ServiceConfig> servicesByName;

    /**
     * The catalog lives entirely outside the jar — no bundled fallback is loaded at runtime.
     * See {@code query-catalog-example.yaml} (bundled as documentation only, never read here)
     * for the expected format.
     */
    public QueryCatalog(@Value("${metabase.external-catalog-path}") String externalCatalogPath) {
        File externalFile = new File(externalCatalogPath);
        if (!externalFile.isFile()) {
            throw new IllegalStateException("Metabase query catalog not found at " + externalFile
                    + ". Create it there before starting this server — see "
                    + "metabase/src/main/resources/query-catalog-example.yaml for the expected format.");
        }
        this.servicesByName = load(new FileSystemResource(externalFile));
        log.info("Loaded Metabase query catalog from {}: {} services, {} total queries",
                externalFile, servicesByName.size(),
                servicesByName.values().stream().mapToInt(s -> s.queries().size()).sum());
    }

    public List<String> serviceNames() {
        return new ArrayList<>(servicesByName.keySet());
    }

    public ServiceConfig getService(String serviceName) {
        ServiceConfig service = servicesByName.get(serviceName);
        if (service == null) {
            throw new IllegalArgumentException("Unknown service '" + serviceName + "', expected one of "
                    + servicesByName.keySet());
        }
        return service;
    }

    public QueryDefinition getQuery(String serviceName, String queryName) {
        ServiceConfig service = getService(serviceName);
        return service.query(queryName).orElseThrow(() -> new IllegalArgumentException(
                "Unknown query '" + queryName + "' for service '" + serviceName + "', expected one of "
                        + service.queries().stream().map(QueryDefinition::name).toList()));
    }

    public int resolveDatabaseId(String serviceName, Environment environment) {
        ServiceConfig service = getService(serviceName);
        return service.databaseId(environment).orElseThrow(() -> new IllegalArgumentException(
                "No database configured for service '" + serviceName + "' in environment '"
                        + environment.lowercase() + "'"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, ServiceConfig> load(Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            Map<String, Object> root = new Yaml().load(in);
            Object servicesRaw = root == null ? null : root.get("services");
            if (!(servicesRaw instanceof Map)) {
                throw new IllegalStateException("Catalog at " + resource + " has no top-level 'services' map");
            }
            Map<String, ServiceConfig> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) servicesRaw).entrySet()) {
                String serviceName = String.valueOf(entry.getKey());
                Map<String, Object> serviceMap = (Map<String, Object>) entry.getValue();
                result.put(serviceName, parseService(serviceName, serviceMap));
            }
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load Metabase query catalog from " + resource, e);
        }
    }

    @SuppressWarnings("unchecked")
    private ServiceConfig parseService(String serviceName, Map<String, Object> serviceMap) {
        Object databaseIdRaw = serviceMap.get("databaseId");
        Map<Environment, Integer> databaseIds = new EnumMap<>(Environment.class);
        if (databaseIdRaw instanceof Map) {
            for (Map.Entry<?, ?> dbEntry : ((Map<?, ?>) databaseIdRaw).entrySet()) {
                Environment env = Environment.fromString(String.valueOf(dbEntry.getKey()));
                databaseIds.put(env, ((Number) dbEntry.getValue()).intValue());
            }
        }

        List<QueryDefinition> queries = new ArrayList<>();
        Object queriesRaw = serviceMap.getOrDefault("queries", List.of());
        if (queriesRaw instanceof List) {
            for (Object queryObj : (List<Object>) queriesRaw) {
                queries.add(parseQuery(serviceName, (Map<String, Object>) queryObj));
            }
        }

        return new ServiceConfig(serviceName, databaseIds, queries);
    }

    @SuppressWarnings("unchecked")
    private QueryDefinition parseQuery(String serviceName, Map<String, Object> queryMap) {
        String name = (String) queryMap.get("name");
        String description = (String) queryMap.get("description");
        String sql = (String) queryMap.get("sql");
        if (name == null || sql == null) {
            throw new IllegalStateException("Catalog entry under service '" + serviceName
                    + "' is missing required 'name' or 'sql' field");
        }
        validateReadOnly(serviceName, name, sql);

        List<QueryParam> params = new ArrayList<>();
        Object paramsRaw = queryMap.getOrDefault("params", List.of());
        if (paramsRaw instanceof List) {
            for (Object paramObj : (List<Object>) paramsRaw) {
                Map<String, Object> paramMap = (Map<String, Object>) paramObj;
                params.add(new QueryParam(
                        (String) paramMap.get("name"),
                        (String) paramMap.getOrDefault("type", "string"),
                        (String) paramMap.get("description")));
            }
        }
        return new QueryDefinition(name, description, sql, params);
    }

    /**
     * Fail-fast guard: reject the whole catalog at boot if any entry is not a plain,
     * single SELECT/WITH statement. This is defense-in-depth on top of the fact that
     * MCP tools never accept raw SQL from a caller in the first place.
     */
    private void validateReadOnly(String serviceName, String queryName, String sql) {
        String stripped = stripLeadingComments(sql).trim();
        String lower = stripped.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("select") || lower.startsWith("with"))) {
            throw new IllegalStateException("Catalog entry '" + serviceName + "/" + queryName
                    + "' must start with SELECT or WITH, found: " + preview(stripped));
        }
        String withoutTrailingSemicolon = stripped.endsWith(";")
                ? stripped.substring(0, stripped.length() - 1)
                : stripped;
        if (withoutTrailingSemicolon.contains(";")) {
            throw new IllegalStateException("Catalog entry '" + serviceName + "/" + queryName
                    + "' contains more than one statement (unexpected ';')");
        }
    }

    private String stripLeadingComments(String sql) {
        String result = sql;
        while (true) {
            String trimmed = result.stripLeading();
            if (trimmed.startsWith("--")) {
                int newline = trimmed.indexOf('\n');
                result = newline >= 0 ? trimmed.substring(newline + 1) : "";
            } else if (trimmed != result) {
                result = trimmed;
            } else {
                return trimmed;
            }
        }
    }

    private String preview(String sql) {
        return sql.length() > 80 ? sql.substring(0, 80) + "..." : sql;
    }
}
