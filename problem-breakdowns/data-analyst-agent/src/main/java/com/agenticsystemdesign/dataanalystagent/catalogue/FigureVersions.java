package com.agenticsystemdesign.dataanalystagent.catalogue;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Keeps the definition of every version for good. Another definition under a version that exists stops the start. */
@Component
public final class FigureVersions {

    /** What makes a number mean what it means. Its owner and its sentences may change without a new version. */
    private record Definition(String meaning, Figure.Unit unit, List<Part> add, List<Part> subtract,
                              Optional<Part> per) { }

    private final JdbcClient records;
    private final JsonMapper json;

    public FigureVersions(Catalogue catalogue, JdbcClient records, JsonMapper json) {
        this.records = records;
        this.json = json;
        catalogue.figures().forEach(this::keep);
    }

    void keep(Figure figure) {
        String definition = json.writeValueAsString(
                new Definition(figure.meaning(), figure.unit(), figure.add(), figure.subtract(), figure.per()));
        records.sql("INSERT INTO desk.figures VALUES (?, ?, ?::jsonb) ON CONFLICT DO NOTHING")
                .params(figure.name(), figure.version(), definition).update();
        boolean same = records.sql("SELECT definition = ?::jsonb FROM desk.figures WHERE name = ? AND version = ?")
                .params(definition, figure.name(), figure.version()).query(Boolean.class).single();
        if (!same) {
            throw new IllegalStateException("%s v%d has another definition than before: give it a new version"
                    .formatted(figure.name(), figure.version()));
        }
    }
}
