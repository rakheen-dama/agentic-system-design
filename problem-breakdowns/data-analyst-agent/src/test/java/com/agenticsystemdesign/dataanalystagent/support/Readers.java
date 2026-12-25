package com.agenticsystemdesign.dataanalystagent.support;

import com.agenticsystemdesign.dataanalystagent.catalogue.CatalogueFile;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import com.agenticsystemdesign.dataanalystagent.desk.Films;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelAdapter;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelGateway;
import com.agenticsystemdesign.dataanalystagent.gateway.Price;
import com.agenticsystemdesign.dataanalystagent.gateway.Retry;
import com.agenticsystemdesign.dataanalystagent.read.FigurePicker;
import com.agenticsystemdesign.dataanalystagent.read.Option;
import com.agenticsystemdesign.dataanalystagent.read.Outcome;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.QuestionReader;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** The question reader as the app builds it, without Spring and without a database. */
public final class Readers {

    public static final List<Cinema> CINEMAS = List.of(new Cinema(1, "Gull Point", "Coast"),
            new Cinema(2, "Ferry Road", "Coast"), new Cinema(3, "Tidewell", "Coast"),
            new Cinema(4, "Lantern Quay", "Coast"), new Cinema(5, "Millfold", "Inland"),
            new Cinema(6, "Old Granary", "Inland"), new Cinema(7, "Highcombe", "Inland"),
            new Cinema(8, "Nettlebridge", "Inland"));
    public static final Sight ALL = new Sight(CINEMAS, CINEMAS);
    public static final Sight COAST = new Sight(CINEMAS, CINEMAS.subList(0, 4));
    public static final List<String> FILMS = List.of("The Salt Road", "Paper Lanterns", "Nine Minutes to Dover",
            "Bramble and the Moon", "The Quiet Ferryman", "Hollow Crown Lane", "Otters!");

    private Readers() { }

    public static FigurePicker picker(ModelAdapter model) {
        ModelGateway gateway = new ModelGateway(model, new Price(0.1, 0.5, 0.01), 8192,
                new Retry(1, Duration.ofMillis(1), Duration.ofMillis(1)));
        return new FigurePicker(new CatalogueFile(), gateway, JsonMapper.builder().build());
    }

    public static QuestionReader reader(ModelAdapter model, List<String> films) {
        Period data = new Period(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 4, 13));
        return new QuestionReader(new CatalogueFile(), new Films(films),
                new Calendar(LocalDate.of(2026, 4, 14), data), picker(model));
    }

    /** The reading of a figure that a person chose, such as "takings" for "at Millfold by week in March". */
    public static Reading chosen(QuestionReader reader, String figure, String question, Sight sight) {
        return ((Outcome.Read) reader.choose(question, new Option.Agreed(figure, List.of()), sight)).reading();
    }
}
