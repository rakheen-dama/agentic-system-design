package com.agenticsystemdesign.multiagentcoordination.mill;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Sedgeholt Mill's three catalogues. */
public final class Mill {

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    public Mill(Collection<Entry> entries) {
        for (Entry entry : entries) {
            if (this.entries.put(entry.id(), entry) != null) {
                throw new IllegalArgumentException("two entries are called " + entry.id());
            }
        }
    }

    /** {@code mill.yaml}. */
    public static Mill load() {
        YAMLMapper yaml = YAMLMapper.builder().build();
        List<Entry> entries = new ArrayList<>();
        try (InputStream file = Mill.class.getResourceAsStream("/mill.yaml")) {
            JsonNode mill = yaml.readTree(file);
            for (Part part : Part.values()) {
                for (JsonNode line : mill.path(part.toString())) {
                    entries.add(new Entry(line.path("id").asString(), part, line.path("name").asString(),
                            line.path("fee").asInt(), line.path("perGuest").asInt(), line.path("hours").asInt(),
                            line.path("socket").asBoolean(), Place.valueOf(line.path("place").asString()),
                            yaml.treeToValue(line.path("facts"), factsOf(part)), line.path("text").asString()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("can't read mill.yaml", e);
        }
        return new Mill(entries);
    }

    private static Class<? extends Facts> factsOf(Part part) {
        return switch (part) {
            case MUSIC -> Facts.Music.class;
            case SUPPER -> Facts.Supper.class;
            case GAMES -> Facts.Games.class;
        };
    }

    public boolean has(Entry entry) {
        return entry.equals(entries.get(entry.id()));
    }

    public List<Entry> entries(Part part) {
        return entries.values().stream().filter(entry -> entry.part() == part).toList();
    }

    public int cheapest(Part part, Party party) {
        return entries(part).stream().mapToInt(entry -> entry.price(party)).min().orElse(0);
    }
}
