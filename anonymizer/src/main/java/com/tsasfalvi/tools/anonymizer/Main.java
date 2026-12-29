package com.tsasfalvi.tools.anonymizer;

import com.tsasfalvi.tools.anonymizer.strategy.AnonymizationStrategy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class Main {

    private static final List<AnonymizationStrategy> STRATEGIES = List.of(new Strategy1(), new Strategy2());

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("Usage: anonymizer <file-path> [strategy]");
            System.err.println("Available strategies: " + STRATEGIES.stream().map(AnonymizationStrategy::name).toList());
            System.exit(1);
        }

        Path inputPath = Path.of(args[0].replaceFirst("^~", System.getProperty("user.home")));
        if (!Files.exists(inputPath)) {
            System.err.println("File not found: " + inputPath);
            System.exit(1);
        }
        if (!Files.isRegularFile(inputPath)) {
            System.err.println("Not a regular file: " + inputPath);
            System.exit(1);
        }

        String filename = inputPath.getFileName().toString();
        AnonymizationStrategy strategy;

        if (args.length >= 2) {
            String requested = args[1];
            strategy = STRATEGIES.stream()
                    .filter(s -> s.name().equalsIgnoreCase(requested))
                    .findFirst()
                    .orElse(null);
            if (strategy == null) {
                System.err.println("Unknown strategy: " + requested);
                System.err.println("Available strategies: " + STRATEGIES.stream().map(AnonymizationStrategy::name).toList());
                System.exit(1);
                return;
            }
        } else {
            List<AnonymizationStrategy> candidates = STRATEGIES.stream()
                    .filter(s -> s.matches(filename))
                    .toList();
            if (candidates.isEmpty()) {
                System.err.println("No strategy matches file: " + filename);
                System.exit(1);
                return;
            }
            if (candidates.size() > 1) {
                System.err.println("Multiple strategies match '" + filename + "': "
                        + candidates.stream().map(AnonymizationStrategy::name).toList());
                System.err.println("Specify the strategy explicitly as the second argument.");
                System.exit(1);
                return;
            }
            strategy = candidates.get(0);
        }

        try {
            String content = Files.readString(inputPath, StandardCharsets.UTF_8);
            String result = strategy.anonymize(content);
            Path outputPath = Path.of("resources", "anon.xml");
            Files.writeString(outputPath, result, StandardCharsets.UTF_8);
            System.out.println("Written to: " + outputPath.toAbsolutePath());
        } catch (IllegalArgumentException e) {
            System.err.println("Anonymization failed: " + e.getMessage());
            throw new RuntimeException(e);
        } catch (Exception e) {
            System.err.println("Unexpected error: " + e.getMessage());
            throw new RuntimeException(e);
        }
    }
}
