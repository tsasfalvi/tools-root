package toolsroot.metabase.model;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public record ServiceConfig(String name, Map<Environment, Integer> databaseIdByEnvironment, List<QueryDefinition> queries) {

    public Optional<Integer> databaseId(Environment environment) {
        return Optional.ofNullable(databaseIdByEnvironment.get(environment));
    }

    public Optional<QueryDefinition> query(String queryName) {
        return queries.stream().filter(q -> q.name().equals(queryName)).findFirst();
    }
}
