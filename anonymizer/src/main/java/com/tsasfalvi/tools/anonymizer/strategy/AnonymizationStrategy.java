package com.tsasfalvi.tools.anonymizer.strategy;

public interface AnonymizationStrategy {
    String name();
    boolean matches(String filename);
    String anonymize(String content) throws Exception;
}
