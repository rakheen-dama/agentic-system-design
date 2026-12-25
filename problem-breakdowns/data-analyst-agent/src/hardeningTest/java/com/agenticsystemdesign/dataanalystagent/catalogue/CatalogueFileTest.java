package com.agenticsystemdesign.dataanalystagent.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The two YAML files, as the reader and the compiler get them. */
class CatalogueFileTest {

    private final Catalogue catalogue = new CatalogueFile();

    @Test
    void theFilesBecomeFiguresPartsAndWords() {
        assertThat(catalogue.figures()).extracting(Figure::name).containsExactly("takings", "box_office", "snack_sales",
                "booking_fees", "refunds", "tickets_sold", "orders", "average_ticket_price", "snacks_per_ticket",
                "takings_per_open_day");

        Figure perDay = catalogue.figure("takings_per_open_day");
        assertThat(perDay.add()).extracting(Part::name).containsExactly("ticket_money", "snack_money", "booking_fees");
        assertThat(perDay.subtract()).containsExactly(
                new Part("refunds", Optional.of("order_facts"), "refunded"));
        assertThat(perDay.per()).contains(new Part("open_days", Optional.empty(), "open"));
        assertThat(perDay.called()).isEmpty();
        assertThat(perDay.byFilm()).isFalse();

        Figure snacks = catalogue.figure("snack_sales");
        assertThat(snacks.called()).containsExactly("snack sales");
        assertThat(snacks.tells()).containsExactlyInAnyOrder("drink", "drinks", "food", "kiosk", "snack", "snacks");
        assertThat(snacks.onlyWith()).containsEntry("food", Set.of("drink", "drinks")).hasSize(3);
        assertThat(catalogue.figure("box_office").byFilm()).isTrue();

        assertThat(catalogue.unclear()).containsEntry("revenue", List.of("takings", "box_office")).hasSize(5);
        assertThat(catalogue.harmless()).contains("a", "please", "i'm", "your").doesNotContain("morning", "show", "from", "every", "");
        assertThatIllegalArgumentException().isThrownBy(() -> catalogue.figure("profit"));
    }
}
