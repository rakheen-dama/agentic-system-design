package com.agenticsystemdesign.dataanalystagent.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The app's own start has kept the ten figures. These are its later starts, with a changed catalogue. */
class FigureVersionsTest extends WithDatabase {

    private static final Part PRICE = new Part("money", Optional.of("ticket_facts"), "price");

    @Autowired private FigureVersions versions;
    @Autowired private JdbcClient records;

    @Test
    void aVersionKeepsItsDefinitionForGood() {
        assertThat(records.sql("SELECT count(*) FROM desk.figures WHERE name <> 'test' AND version = 1").query(Integer.class).single())
                .isEqualTo(10);
        versions.keep(figure(1, "Finance", PRICE));
        versions.keep(figure(1, "Catering", PRICE)); // another owner, the same number

        Part changed = new Part("money", Optional.of("ticket_facts"), "price * 2");
        assertThatIllegalStateException().isThrownBy(() -> versions.keep(figure(1, "Finance", changed)))
                .withMessage("test v1 has another definition than before: give it a new version");
        versions.keep(figure(2, "Finance", changed));
        versions.keep(figure(1, "Finance", PRICE));
        for (Figure other : List.of(new Figure("test", 1, "Finance", "a test", "a test", Figure.Unit.POUNDS, List.of(PRICE),
                List.of(), Optional.of(PRICE), false, List.of()), new Figure("test", 1, "Finance", "a test", "a test",
                Figure.Unit.POUNDS, List.of(PRICE), List.of(PRICE), Optional.empty(), false, List.of()))) {
            assertThatIllegalStateException().as("divided by something, or less something")
                    .isThrownBy(() -> versions.keep(other));
        }
    }

    private static Figure figure(int version, String owner, Part part) {
        return new Figure("test", version, owner, "a test", "a test", Figure.Unit.POUNDS, List.of(part),
                List.of(), Optional.empty(), false, List.of());
    }
}
