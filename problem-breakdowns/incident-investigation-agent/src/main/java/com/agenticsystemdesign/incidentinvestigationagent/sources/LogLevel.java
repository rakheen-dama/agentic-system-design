package com.agenticsystemdesign.incidentinvestigationagent.sources;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The one definition of log levels as the tools show and filter them. Pure.
 *
 * <p>Systems spell levels their own way (Postgres writes {@code WARNING} and {@code LOG}), so a line's level is
 * normalised to a known name. A level is printed outside the untrusted wrapper, so anything unknown (an injected
 * "level") becomes {@link #OTHER}. A filter on a normalised level matches every spelling of it: {@code WARN} finds
 * lines stored as {@code WARNING}.
 */
public final class LogLevel {

    public static final String OTHER = "OTHER";

    private static final Set<String> KNOWN = Set.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL");
    private static final Map<String, String> ALIASES = Map.of("WARNING", "WARN", "CRITICAL", "FATAL");

    private LogLevel() { }

    public static String normalise(String raw) {
        String l = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        return KNOWN.contains(l) ? l : ALIASES.getOrDefault(l, OTHER);
    }

    /** The stored spellings (upper case) that normalise to {@code level}: {@code WARN} gives WARN and WARNING. */
    public static List<String> spellings(String level) {
        String l = normalise(level);
        return Stream.concat(Stream.of(l), ALIASES.entrySet().stream().filter(a -> a.getValue().equals(l))
                .map(Map.Entry::getKey).sorted()).toList();
    }
}
