package com.agenticsystemdesign.dataanalystagent.catalogue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The agreed figures, from {@code catalogue.yaml}. A name in it that leads nowhere stops the start. */
@Component
public final class Catalogue {

    private record Entries(Map<String, PartEntry> parts, List<FigureEntry> figures) { }

    private record PartEntry(String table, String value, String days) { }

    private record FigureEntry(String name, int version, String owner, String says, String detail, Figure.Unit unit,
                               List<String> add, List<String> subtract, String per, Boolean byFilm,
                               List<String> asked) { }

    private final List<Figure> figures;

    public Catalogue() {
        Entries file = read();
        figures = file.figures().stream().map(entry -> figure(entry, file.parts())).toList();
        if (figures.stream().map(Figure::name).distinct().count() < figures.size()) {
            throw new IllegalStateException("catalogue.yaml has two figures of one name");
        }
    }

    public List<Figure> figures() {
        return figures;
    }

    /** @throws IllegalArgumentException if there is none of this name */
    public Figure figure(String name) {
        return figures.stream().filter(figure -> figure.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no figure " + name));
    }

    private static Figure figure(FigureEntry entry, Map<String, PartEntry> parts) {
        String meaning = entry.detail() == null ? entry.says() : entry.says() + " (" + entry.detail() + ")";
        return new Figure(entry.name(), entry.version(), entry.owner(), entry.says(), meaning, entry.unit(),
                parts(entry.add(), parts), parts(entry.subtract(), parts),
                Optional.ofNullable(entry.per()).map(name -> part(name, parts)), Boolean.TRUE.equals(entry.byFilm()),
                List.copyOf(entry.asked()));
    }

    private static List<Part> parts(List<String> names, Map<String, PartEntry> parts) {
        return names == null ? List.of() : names.stream().map(name -> part(name, parts)).toList();
    }

    private static Part part(String name, Map<String, PartEntry> parts) {
        PartEntry entry = parts.get(name);
        if (entry == null) {
            throw new IllegalStateException("catalogue.yaml has no part " + name);
        }
        return new Part(name, Optional.ofNullable(entry.table()), entry.table() == null ? entry.days() : entry.value());
    }

    private static Entries read() {
        try (InputStream in = Catalogue.class.getResourceAsStream("/catalogue.yaml")) {
            return YAMLMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build().readValue(in, Entries.class);
        } catch (IOException e) {
            throw new UncheckedIOException("can't read catalogue.yaml", e);
        }
    }
}
