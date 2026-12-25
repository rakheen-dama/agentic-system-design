package com.agenticsystemdesign.dataanalystagent.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The YAML file, as the reader and the compiler get it. */
class CatalogueTest {

    private final Catalogue catalogue = new Catalogue();

    @Test
    void theFileBecomesFiguresPartsAndSentences() {
        assertThat(catalogue.figures()).extracting(Figure::name).containsExactly("takings", "box_office", "snack_sales",
                "booking_fees", "refunds", "tickets_sold", "orders", "average_ticket_price", "snacks_per_ticket",
                "takings_per_open_day");

        Figure perDay = catalogue.figure("takings_per_open_day");
        assertThat(perDay.add()).extracting(Part::name).containsExactly("ticket_money", "snack_money", "booking_fees");
        assertThat(perDay.subtract()).containsExactly(
                new Part("refunds", Optional.of("order_facts"), "refunded"));
        assertThat(perDay.per()).contains(new Part("open_days", Optional.empty(), "open"));
        assertThat(perDay.byFilm()).isFalse();
        assertThat(perDay.asked()).containsExactly("takings per open day [at {place}] [{split}] {when}");
        assertThat(catalogue.figure("box_office").byFilm()).isTrue();
        assertThat(catalogue.figures()).flatExtracting(Figure::asked).hasSize(29);

        Figure refunds = catalogue.figure("refunds");
        assertThat(refunds.says()).as("what the model reads").isEqualTo("money given back to customers");
        assertThat(refunds.meaning()).as("what a person reads")
                .isEqualTo("money given back to customers (counted on the day on which their order was paid)");
        assertThat(perDay.says()).as("what the model reads").isEqualTo("takings for each day a cinema was open");
        assertThat(perDay.meaning()).as("what a person reads").contains("an average, not each day's takings");
        assertThat(perDay.version()).as("version 1 didn't say so").isEqualTo(2);
        assertThatIllegalArgumentException().isThrownBy(() -> catalogue.figure("profit"));
    }
}
