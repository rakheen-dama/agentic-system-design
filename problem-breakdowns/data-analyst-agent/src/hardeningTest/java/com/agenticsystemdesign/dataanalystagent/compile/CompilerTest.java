package com.agenticsystemdesign.dataanalystagent.compile;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The text of the compiled SQL. That its figures are right is EveryFigureTest's to say, on a real Postgres. */
class CompilerTest {

    private static final List<Cinema> CINEMAS =
            List.of(new Cinema(1, "Ferry Road", "Coast"), new Cinema(2, "Miller's Yard", "Inland"));

    @Test
    void thePartsOfAFigureStandUnderEachOther() {
        // One line for every cinema and day first, so that a closed cinema shows as 0.00.
        assertThat(sql("takings", "at Ferry Road on 11 April")).isEqualTo("""
                WITH line (cinema, region, business_day, film, top, bottom) AS (
                  SELECT c.name, c.region, d.day::date, NULL, 0, 0 FROM mart.cinemas c JOIN mart.access USING (cinema_id)
                    CROSS JOIN generate_series(date '2026-04-11', date '2026-04-11', interval '1 day') AS d(day)
                  UNION ALL SELECT cinema, region, business_day, film, price, 0 FROM mart.ticket_facts
                  UNION ALL SELECT cinema, region, business_day, NULL, amount, 0 FROM mart.snack_facts
                  UNION ALL SELECT cinema, region, business_day, NULL, booking_fee, 0 FROM mart.order_facts
                  UNION ALL SELECT cinema, region, business_day, NULL, -refunded, 0 FROM mart.order_facts
                )
                SELECT coalesce(sum(top), 0) AS takings FROM line
                WHERE business_day BETWEEN date '2026-04-11' AND date '2026-04-11' AND cinema = 'Ferry Road'""");
    }

    @Test
    void namesAreQuotedAndARegionIsNoCinema() {
        assertThat(sql("tickets_sold", "for Dover's End at Miller's Yard yesterday"))
                .endsWith(" AND cinema = 'Miller''s Yard' AND film = 'Dover''s End'");
        assertThat(sql("orders", "at the Coast cinemas by week in March")).endsWith("""
                 AND region = 'Coast'
                GROUP BY GROUPING SETS ((1), ()) ORDER BY 1 NULLS LAST""");
    }

    private static String sql(String figure, String question) {
        return new Compiler().compile(Readers.chosen(Readers.reader(new ScriptedModel(), List.of("Dover's End")),
                figure, question, new Sight(CINEMAS, CINEMAS))).sql();
    }
}
