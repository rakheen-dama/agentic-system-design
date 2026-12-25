package com.agenticsystemdesign.dataanalystagent.compile;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.QuestionReader;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import com.agenticsystemdesign.dataanalystagent.support.ByHand;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Every figure with every split, for all cinemas, one cinema and one region, and by film where it can be told. */
class EveryFigureTest extends WithDatabase {

    /** Whole and cut weeks and months, and the three weeks in which Lantern Quay was closed. */
    private static final Period SPRING = new Period(LocalDate.of(2026, 2, 26), LocalDate.of(2026, 4, 13));

    @Autowired private Catalogue catalogue;
    @Autowired private QuestionReader reader;
    @Autowired private Compiler compiler;
    @Autowired private People people;

    private Sight sight;

    @BeforeEach
    void addUpTheTillsByHand() {
        ByHand.setUp(superuser());
        sight = people.sight(people.find("Edda").orElseThrow());
    }

    @AfterEach
    void cleanUp() {
        ByHand.remove(superuser());
    }

    @Test
    void everySplitOfEveryFigureEqualsSqlWrittenByHand() throws Exception {
        List<String> wrong = new ArrayList<>();
        int compared = 0;
        try (Connection connection = logins.open(Login.ALL)) {
            JdbcClient clean = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            for (Figure figure : catalogue.figures()) {
                for (String film : figure.byFilm() ? new String[] {null, "The Quiet Ferryman"} : new String[] {null}) {
                    for (String place : Arrays.asList(null, "Lantern Quay", "Inland")) {
                        for (Split split : Split.values()) {
                            if (split == Split.FILM && !figure.byFilm()) {
                                continue;
                            }
                            compared++;
                            if (!same(clean, figure, place, film, split)) {
                                wrong.add("%s %s %s %s".formatted(figure.name(), place, film, split));
                            }
                        }
                    }
                }
            }
        }
        assertThat(wrong).isEmpty();
        assertThat(compared).isEqualTo(10 * 3 * 6 + 3 * 3 + 3 * 3 * 7);
    }

    /** A line that the hand-written SQL doesn't have is one without sales: nothing, or no average. */
    private boolean same(JdbcClient clean, Figure figure, String place, String film, Split split) {
        String question = "26 February to 13 April" + (place == null ? "" : " at " + place)
                + (film == null ? "" : " for " + film) + (split == Split.NONE ? "" : " by " + split);
        Map<String, BigDecimal> compiled = compiled(clean, figure.name(), question, sight);
        Map<String, BigDecimal> expected = ByHand.figures(superuser(),
                ByHand.sql(figure.name(), place, film, split, SPRING));
        expected.putAll(ByHand.figures(superuser(), ByHand.sql(figure.name(), place, film, Split.NONE, SPRING)));
        return compiled.keySet().containsAll(expected.keySet()) && compiled.entrySet().stream().allMatch(line -> {
            BigDecimal byHand = expected.get(line.getKey());
            return byHand == null ? line.getValue() == null || line.getValue().signum() == 0
                    : line.getValue() != null && line.getValue().compareTo(byHand) == 0;
        });
    }

    /** The compiled SQL names no one's cinemas: the login decides which lines there are, also the empty ones. */
    @Test
    void theLoginDecidesWhichCinemasAreSummed() throws Exception {
        Sight coast = people.sight(people.find("Piers").orElseThrow());
        try (Connection connection = logins.open(Login.COAST)) {
            JdbcClient clean = JdbcClient.create(new SingleConnectionDataSource(connection, true));
            assertThat(compiled(clean, "takings", "last weekend", coast))
                    .containsExactly(Map.entry("all", new BigDecimal("12108.20")));
            assertThat(compiled(clean, "takings", "on 15 March by cinema", coast))
                    .containsOnlyKeys("Gull Point", "Ferry Road", "Tidewell", "Lantern Quay", "all")
                    .hasEntrySatisfying("Lantern Quay", closed -> assertThat(closed).isZero());
        }
    }

    private Map<String, BigDecimal> compiled(JdbcClient clean, String figure, String question, Sight sight) {
        return ByHand.figures(clean, compiler.compile(Readers.agreed(reader, figure, question, sight)).sql());
    }
}
