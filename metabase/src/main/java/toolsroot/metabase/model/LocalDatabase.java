package toolsroot.metabase.model;

/**
 * Connection details for one service's local Docker database.
 *
 * @param jdbcUrl        e.g. {@code jdbc:postgresql://localhost:5433/postgres}
 * @param username       database user
 * @param password       database password
 * @param composeDir     directory of the service repo that holds the docker-compose file (host path)
 * @param composeService compose service name of the database container, e.g. {@code ps-postgres}
 */
public record LocalDatabase(String jdbcUrl, String username, String password,
                            String composeDir, String composeService) {
}
