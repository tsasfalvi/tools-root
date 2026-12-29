package toolsroot.metabase;

import toolsroot.metabase.model.LocalDatabase;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;
import java.util.Optional;

/**
 * Per-service local databases, configured in {@code ~/.config/tools-root/metabase-mcp.yaml} under
 * {@code metabase.local.services.<service-name>}.
 */
@ConfigurationProperties(prefix = "metabase.local")
public record LocalDatabaseProperties(Map<String, LocalDatabase> services) {

    public LocalDatabaseProperties {
        services = services == null ? Map.of() : Map.copyOf(services);
    }

    public Optional<LocalDatabase> database(String service) {
        return Optional.ofNullable(services.get(service));
    }
}
