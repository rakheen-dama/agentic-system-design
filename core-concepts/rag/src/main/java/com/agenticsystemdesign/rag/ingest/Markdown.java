package com.agenticsystemdesign.rag.ingest;

import java.util.ArrayList;
import java.util.List;

/**
 * Just enough Markdown for chunking: headings and blocks, with fenced code treated as opaque (a {@code ##} or a
 * blank line inside a fence is code, not structure). Pure.
 */
final class Markdown {

    private Markdown() { }

    /** A run of text under one heading; {@code heading} is empty for text before the first one. */
    record Section(String heading, String text) { }

    /** The body without its {@code # Title} line, cut at every heading of exactly {@code level} hashes. */
    static List<Section> sections(String body, int level) {
        String marker = "#".repeat(level) + " ";
        List<Section> sections = new ArrayList<>();
        String heading = "";
        StringBuilder text = new StringBuilder();
        Fence fence = new Fence();
        boolean seenContent = false;
        for (String line : body.split("\n", -1)) {
            boolean inFence = fence.read(line);
            if (!inFence && !seenContent && line.startsWith("# ")) {
                continue; // the document title: the heading path carries it
            }
            seenContent |= !line.isBlank();
            if (!inFence && line.startsWith(marker)) {
                add(sections, heading, text);
                heading = line.substring(marker.length()).strip();
                text.setLength(0);
            } else {
                text.append(line).append('\n');
            }
        }
        add(sections, heading, text);
        return sections;
    }

    /**
     * Paragraphs, list runs and code blocks, split at blank lines outside fences. A block that ends with a colon
     * ("Roll back to the last healthy tag:") introduces the next one, so the two stay together.
     */
    static List<String> blocks(String text) {
        List<String> raw = new ArrayList<>();
        StringBuilder block = new StringBuilder();
        Fence fence = new Fence();
        for (String line : text.split("\n", -1)) {
            boolean inFence = fence.read(line);
            if (!inFence && line.isBlank()) {
                flush(raw, block);
            } else {
                block.append(line).append('\n');
            }
        }
        flush(raw, block);
        List<String> blocks = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            String b = raw.get(i);
            while (b.endsWith(":") && i + 1 < raw.size()) {
                b = b + "\n\n" + raw.get(++i);
            }
            blocks.add(b);
        }
        return blocks;
    }

    /** A block holding a fence anywhere ("Run this:" then the command stays one block, see {@link #blocks}). */
    static boolean isCode(String block) {
        return block.lines().anyMatch(l -> Fence.opening(l) != null);
    }

    /**
     * Last resort for a piece the embedder can't read whole: cut at line ends, and a line still too long at
     * character boundaries, each piece at most {@code maxTokens}. Used only past the embedder's limit, so ordinary
     * code blocks and words are never cut.
     */
    static List<String> hardSplit(String text, int maxTokens, java.util.function.ToIntFunction<String> tokens) {
        List<String> pieces = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            for (String part : tokens.applyAsInt(line) <= maxTokens ? List.of(line) : slices(line, maxTokens, tokens)) {
                String joined = run.isEmpty() ? part : run + "\n" + part;
                if (!run.isEmpty() && tokens.applyAsInt(joined) > maxTokens) {
                    pieces.add(run.toString());
                    run.setLength(0);
                    run.append(part);
                } else {
                    run.setLength(0);
                    run.append(joined);
                }
            }
        }
        if (!run.isEmpty()) {
            pieces.add(run.toString());
        }
        return pieces;
    }

    /** Character slices of one over-long line or word, each at most {@code maxTokens}. */
    static List<String> slices(String line, int maxTokens, java.util.function.ToIntFunction<String> tokens) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < line.length()) {
            int lo = start + 1;
            int hi = line.length();
            while (lo < hi) { // the longest slice from start that still fits
                int mid = (lo + hi + 1) >>> 1;
                if (tokens.applyAsInt(line.substring(start, mid)) <= maxTokens) {
                    lo = mid;
                } else {
                    hi = mid - 1;
                }
            }
            out.add(line.substring(start, lo));
            start = lo;
        }
        return out;
    }

    /**
     * Fence state per CommonMark: a fence opens with three or more backticks or tildes, and closes only with the
     * same character, at least as many, and nothing but whitespace after them. A shorter or different fence inside
     * stays code (found in review: a three-backtick line ended a four-backtick block).
     */
    static final class Fence {

        private String open; // the opening run, e.g. "````", or null outside a fence

        /** Reads one line; true when the line is part of a fence (its opening and closing lines included). */
        boolean read(String line) {
            String s = line.stripLeading();
            if (open == null) {
                open = opening(line);
                return open != null;
            }
            char c = open.charAt(0);
            int n = 0;
            while (n < s.length() && s.charAt(n) == c) {
                n++;
            }
            if (n >= open.length() && s.substring(n).isBlank()) {
                open = null;
            }
            return true;
        }

        static String opening(String line) {
            String s = line.stripLeading();
            if (s.isEmpty() || (s.charAt(0) != '`' && s.charAt(0) != '~')) {
                return null;
            }
            char c = s.charAt(0);
            int n = 0;
            while (n < s.length() && s.charAt(n) == c) {
                n++;
            }
            if (n < 3 || (c == '`' && s.substring(n).contains("`"))) {
                return null;
            }
            return s.substring(0, n);
        }
    }

    private static void add(List<Section> sections, String heading, StringBuilder text) {
        String t = text.toString().strip();
        if (!t.isEmpty() || !heading.isEmpty()) {
            sections.add(new Section(heading, t));
        }
    }

    private static void flush(List<String> blocks, StringBuilder block) {
        String b = block.toString().stripTrailing(); // leading indentation stays: a list item's code fence
        if (!b.isBlank()) {
            blocks.add(b);
        }
        block.setLength(0);
    }
}
