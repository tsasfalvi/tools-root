package toolsroot.metabase.model;

import java.util.List;

public record QueryDefinition(String name, String description, String sql, List<QueryParam> params) {

    public QueryParam param(String name) {
        return params.stream()
                .filter(p -> p.name().equals(name))
                .findFirst()
                .orElse(null);
    }
}
