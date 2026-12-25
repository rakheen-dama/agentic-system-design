package com.agenticsystemdesign.dataanalystagent.catalogue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** {@code catalogue.yaml} and {@code words.yaml}. A name in them that leads nowhere stops the start. */
@Component
public final class CatalogueFile implements Catalogue {

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private record Entries(Map<String, PartEntry> parts, List<FigureEntry> figures,
                           Map<String, List<String>> unclear) { }

    private record PartEntry(String table, String value, String days) { }

    private record FigureEntry(String name, List<String> called, int version, String owner, String says,
                               Figure.Unit unit, List<String> add, List<String> subtract, String per, Boolean byFilm,
                               String tells, String also, Map<String, String> onlyWith) { }

    private record Words(String harmless) { }

    private final List<Figure> figures;
    private final Map<String, List<String>> unclear;
    private final Set<String> harmless;

    public CatalogueFile() {
        Entries file = read("/catalogue.yaml", Entries.class);
        figures = file.figures().stream().map(entry -> figure(entry, file.parts())).toList();
        if (figures.stream().map(Figure::name).distinct().count() < figures.size()) {
            throw new IllegalStateException("catalogue.yaml has two figures of one name");
        }
        unclear = Map.copyOf(file.unclear());
        unclear.values().forEach(names -> names.forEach(this::figure));
        harmless = words(read("/words.yaml", Words.class).harmless());
    }

    @Override
    public List<Figure> figures() {
        return figures;
    }

    @Override
    public Figure figure(String name) {
        return figures.stream().filter(figure -> figure.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no figure " + name));
    }

    @Override
    public Map<String, List<String>> unclear() {
        return unclear;
    }

    @Override
    public Set<String> harmless() {
        return harmless;
    }

    private static Figure figure(FigureEntry entry, Map<String, PartEntry> parts) {
        Map<String, Set<String>> onlyWith = new HashMap<>();
        if (entry.onlyWith() != null) {
            entry.onlyWith().forEach((word, others) -> onlyWith.put(word, words(others)));
        }
        return new Figure(entry.name(), entry.version(), entry.owner(), entry.says(), entry.unit(),
                parts(entry.add(), parts), parts(entry.subtract(), parts),
                Optional.ofNullable(entry.per()).map(name -> part(name, parts)), Boolean.TRUE.equals(entry.byFilm()),
                entry.called() == null ? List.of() : List.copyOf(entry.called()), words(entry.tells()),
                words(entry.also()), Map.copyOf(onlyWith));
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

    private static Set<String> words(String text) {
        return Set.copyOf(List.of(text.split(" ")));
    }

    private static <T> T read(String file, Class<T> type) {
        try (InputStream in = CatalogueFile.class.getResourceAsStream(file)) {
            return YAML.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException("can't read " + file, e);
        }
    }
}
