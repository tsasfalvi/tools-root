package toolsroot.anonymizer.strategy;

/**
 * A pluggable anonymization strategy. Implementations are discovered via {@link java.util.ServiceLoader}:
 * list the fully qualified class name in
 * {@code META-INF/services/toolsroot.anonymizer.strategy.AnonymizationStrategy}.
 * Other repos can add their own strategies by putting a jar with such a registration on the classpath.
 */
public interface AnonymizationStrategy {
    String name();
    boolean matches(String filename);
    String anonymize(String content) throws Exception;

    /** Fallback used by {@code Main} when no strategy matches the file name: recognise the dump by its content. */
    default boolean matchesContent(String content) {
        return false;
    }
}
