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
        boolean inFence = false;
        boolean seenContent = false;
        for (String line : body.split("\n", -1)) {
            if (isFence(line)) {
                inFence = !inFence;
            }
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
        boolean inFence = false;
        for (String line : text.split("\n", -1)) {
            if (isFence(line)) {
                inFence = !inFence;
            }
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

    static boolean isCode(String block) {
        return isFence(block.lines().findFirst().orElse(""));
    }

    private static boolean isFence(String line) {
        String s = line.stripLeading();
        return s.startsWith("```") || s.startsWith("~~~");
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
