package toolsroot.opensearch.model;

import java.util.Arrays;
import java.util.Locale;

public enum Environment {
    INT,
    PREPROD;

    public static Environment fromString(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("environment is required, expected one of " + Arrays.toString(values()));
        }
        try {
            return Environment.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown environment '" + value + "', expected one of " + Arrays.toString(values()));
        }
    }

    public String lowercase() {
        return name().toLowerCase(Locale.ROOT);
    }
}
