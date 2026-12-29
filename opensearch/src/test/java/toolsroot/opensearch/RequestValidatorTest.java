package toolsroot.opensearch;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestValidatorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsIndexPatterns() {
        assertThat(RequestValidator.index("products-*")).isEqualTo("products-*");
        assertThat(RequestValidator.index("a_b.c,d")).isEqualTo("a_b.c,d");
    }

    @Test
    void rejectsPathTricks() {
        assertThatThrownBy(() -> RequestValidator.index("_all/_delete_by_query")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RequestValidator.index("a/../b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RequestValidator.index("x?pretty")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RequestValidator.index(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void capsAndDefaultsSize() throws Exception {
        JsonNode capped = mapper.readTree(RequestValidator.searchBody(mapper, "{\"size\":5000}", 100));
        assertThat(capped.path("size").asInt()).isEqualTo(100);
        JsonNode defaulted = mapper.readTree(RequestValidator.searchBody(mapper, "", 100));
        assertThat(defaulted.path("size").asInt()).isEqualTo(10);
    }

    @Test
    void rejectsNonObjectBody() {
        assertThatThrownBy(() -> RequestValidator.searchBody(mapper, "[1]", 100)).isInstanceOf(IllegalArgumentException.class);
    }
}
