package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.sources.LogLine;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Groups log lines by what they say rather than by their values. Pure.
 *
 * <p>A line's fingerprint is its level and its message with the values stripped: durations become {@code <dur>},
 * plain numbers {@code <n>}, and any token with a digit in it (ids, hex, versions) {@code <id>}. Twelve thousand
 * timeouts that differ only by order id and attempt are one group. A group's id is a hash of stream, level and
 * fingerprint, so the same pattern has the same id in every search and {@code get_log_group} can find it again.
 */
public final class LogGroups {

    /** Lines with one fingerprint, oldest first. */
    public record Group(String id, String level, String fingerprint, List<LogLine> lines) {

        public long count() {
            return lines.size();
        }

        public Instant first() {
            return lines.getFirst().ts();
        }

        public Instant last() {
            return lines.getLast().ts();
        }

        /** Up to three lines that show the group: the first, one from the middle and the last. */
        public List<LogLine> samples(int max) {
            List<Integer> at = max >= 3 ? List.of(0, lines.size() / 2, lines.size() - 1) : List.of(0);
            return at.stream().distinct().limit(max).map(lines::get).toList();
        }
    }

    private static final Pattern DURATION = Pattern.compile("\\b\\d+(?:\\.\\d+)?\\s?(?:ms|us|µs|ns|s|sec|min|h)\\b");
    private static final Pattern TOKEN_WITH_DIGIT = Pattern.compile("[A-Za-z0-9_.-]*\\d[A-Za-z0-9_.-]*");

    private LogGroups() { }

    public static String fingerprint(String message) {
        String m = DURATION.matcher(message == null ? "" : message).replaceAll("<dur>");
        return TOKEN_WITH_DIGIT.matcher(m).replaceAll(t -> t.group().matches("[\\d.]+") ? "<n>" : "<id>");
    }

    /** Groups, most lines first (ties: the one that started first). */
    public static List<Group> group(String stream, List<LogLine> lines) {
        Map<String, List<LogLine>> byKey = new LinkedHashMap<>();
        for (LogLine line : lines.stream().sorted(Comparator.comparing(LogLine::ts)).toList()) {
            byKey.computeIfAbsent(level(line.level()) + "\u0000" + fingerprint(line.message()), k -> new ArrayList<>())
                    .add(line);
        }
        return byKey.entrySet().stream()
                .map(e -> {
                    String[] key = e.getKey().split("\u0000", 2);
                    return new Group(id(stream, key[0], key[1]), key[0], key[1], List.copyOf(e.getValue()));
                })
                .sorted(Comparator.comparingLong(Group::count).reversed().thenComparing(Group::first))
                .toList();
    }

    /**
     * A level is printed outside the untrusted wrapper, so it is normalised to a known name: a source that writes
     * anything else (an injected "level") shows as OTHER.
     */
    static String level(String raw) {
        String l = raw == null ? "" : raw.strip().toUpperCase(java.util.Locale.ROOT);
        return switch (l) {
            case "TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL" -> l;
            case "WARNING" -> "WARN";
            case "CRITICAL" -> "FATAL";
            default -> "OTHER";
        };
    }

    static String id(String stream, String level, String fingerprint) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((stream + "|" + level + "|" + fingerprint).getBytes(StandardCharsets.UTF_8));
            return "lg-" + HexFormat.of().formatHex(hash, 0, 3);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
