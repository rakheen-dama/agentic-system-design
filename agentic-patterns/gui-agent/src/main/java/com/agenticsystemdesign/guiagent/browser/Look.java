package com.agenticsystemdesign.guiagent.browser;

import java.util.List;
import java.util.Optional;

/**
 * The page as the driver saw it: its address, its heading, and its links, buttons and plain rows in the page's order.
 *
 * @param refused    the origins the browser asked for and the wall refused since the last look
 * @param screenshot where a picture of it was saved, or null
 */
public record Look(String url, String page, List<Element> elements, List<String> refused, String screenshot) {

    public Look {
        elements = List.copyOf(elements);
        refused = refused == null ? List.of() : List.copyOf(refused);
    }

    public Optional<Element> find(int number) {
        return elements.stream().filter(e -> e.pressable() && e.number() == number).findFirst();
    }

    /** The elements that read exactly as {@code element} does, whatever their number. */
    public List<Element> reading(Element element) {
        return elements.stream().filter(e -> e.pressable() && e.reads(element)).toList();
    }

    /** How many plain rows on this page read {@code row}. */
    public long rows(String row) {
        return elements.stream().filter(e -> !e.pressable() && e.row().equals(row)).count();
    }

    Look withScreenshot(String path) {
        return new Look(url, page, elements, refused, path);
    }
}
