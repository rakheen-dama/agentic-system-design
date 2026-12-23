package com.agenticsystemdesign.codereviewbot.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Marrow Lane's sources, straight from the fixtures: for tests that need no git and no database. */
public final class World {

    private static final Path ROOT = Path.of("src/main/resources/world/allotments");

    private World() { }

    public static Map<String, String> base() {
        return read(ROOT.resolve("base"));
    }

    /** The base with a pull request's files laid over it. */
    public static Map<String, String> head(String pullRequest) {
        Map<String, String> head = base();
        head.putAll(read(ROOT.resolve("prs").resolve(pullRequest)));
        return head;
    }

    /** Every pull request's branch. */
    public static List<String> pullRequests() {
        try (var folders = Files.list(ROOT.resolve("prs"))) {
            return folders.map(f -> f.getFileName().toString()).filter(n -> !n.startsWith(".")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, String> read(Path root) {
        Map<String, String> files = new TreeMap<>();
        try (var walk = Files.walk(root)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                files.put(root.relativize(file).toString(), Files.readString(file));
            }
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
