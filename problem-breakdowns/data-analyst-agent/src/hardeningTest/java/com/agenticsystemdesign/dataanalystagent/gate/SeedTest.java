package com.agenticsystemdesign.dataanalystagent.gate;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import com.agenticsystemdesign.dataanalystagent.desk.DeskProperties;
import com.agenticsystemdesign.dataanalystagent.desk.Films;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The data that every figure on screen comes from, and who may see it. */
class SeedTest extends WithDatabase {

    @Autowired private DeskProperties desk;
    @Autowired private People people;
    @Autowired private Calendar calendar;
    @Autowired private Films films;

    @Test
    void theFiguresOnScreenComeOutOfTheSeed() throws Exception {
        String lastWeekend = "business_day BETWEEN '2026-04-11' AND '2026-04-12'";
        assertFigure("23771.80", "sum(takings) FROM order_facts WHERE " + lastWeekend);
        assertFigure("17775.00", "sum(price) FROM ticket_facts WHERE " + lastWeekend);
        assertFigure("2021.70",
                "sum(takings) FROM order_facts WHERE cinema = 'Ferry Road' AND business_day = '2026-04-11'");
        assertFigure("7612.40", "sum(takings) FROM order_facts WHERE cinema = 'Lantern Quay' "
                + "AND business_day BETWEEN '2026-03-01' AND '2026-03-31'");
        assertFigure("20019",
                "count(*) FROM ticket_facts WHERE business_day BETWEEN '2026-03-01' AND '2026-03-31'");

        assertThat(calendar.data()).isEqualTo(new Period(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 4, 13)));
        assertThat(films.titles()).hasSize(7).startsWith("The Salt Road").endsWith("Otters!");
    }

    private void assertFigure(String expected, String query) throws Exception {
        assertThat(one(Login.ALL, "SELECT " + query, String.class)).as(query).isEqualTo(expected);
    }

    @Test
    void theCleanTablesHoldWhatTheTillsWrote() throws Exception {
        assertFigure("0", """
                count(*) FROM order_facts o WHERE takings <> ticket_money + snack_money + booking_fee - refunded
                   OR ticket_money <> (SELECT coalesce(sum(price), 0) FROM ticket_facts WHERE order_id = o.order_id)
                   OR snack_money <> (SELECT coalesce(sum(amount), 0) FROM snack_facts WHERE order_id = o.order_id)""");
        assertFigure("t", """
                (SELECT sum(takings) FROM order_facts)
                  = (SELECT sum(price) FROM till.tickets) + (SELECT sum(amount) FROM till.snacks)
                  + (SELECT sum(booking_fee) FROM till.orders) - (SELECT sum(amount) FROM till.refunds)""");
    }

    /** Whoever adds a table to the clean ones has to say who may see its rows. */
    @Test
    void everyCleanTableButCinemasAndClosuresHasAPolicy() {
        assertThat(superuser().sql("""
                SELECT tablename FROM pg_tables t WHERE schemaname = 'mart' AND NOT (rowsecurity AND EXISTS
                  (SELECT 1 FROM pg_policies p WHERE p.schemaname = 'mart' AND p.tablename = t.tablename))""")
                .query(String.class).list()).containsExactlyInAnyOrder("cinemas", "closures");
    }

    /** What the planner knew about a hidden cinema's rows could be read off the order of an answer's rows. */
    @Test
    void thePlannerKeepsNoStatisticsAboutFacts() {
        List<String> targets = superuser().sql("""
                SELECT coalesce(attstattarget::text, 'default') FROM pg_attribute JOIN pg_class c ON c.oid = attrelid
                WHERE relnamespace = 'mart'::regnamespace AND relkind = 'r' AND relname LIKE '%facts' AND attnum > 0""")
                .query(String.class).list();
        assertThat(targets).hasSizeGreaterThan(30).containsOnly("0");
    }

    /**
     * The tills number orders across all cinemas: between two of one's own, the missing numbers were the other region's
     * orders. And a row's place on disk, which every query can read as {@code ctid}, showed the same gaps.
     */
    @Test
    void neitherNumbersNorPlacesOfRowsHaveGapsWhereOtherCinemasAre() throws Exception {
        for (String table : List.of("order_facts order_id", "ticket_facts ticket_id", "snack_facts snack_id")) {
            String name = table.split(" ")[0];
            String id = table.split(" ")[1];
            assertThat(one(Login.COAST, "SELECT string_agg(DISTINCT gap::text, ',') FROM (SELECT %2$s - lag(%2$s) OVER "
                    .formatted(name, id) + "(PARTITION BY cinema_id ORDER BY %2$s) AS gap FROM %1$s) x"
                    .formatted(name, id), String.class)).as(table).isEqualTo("1");
            assertThat(superuser().sql("SELECT count(*) FROM (SELECT cinema_id, lag(cinema_id) OVER (ORDER BY ctid) AS before "
                    + "FROM mart.%s) x WHERE cinema_id <> before".formatted(name)).query(Integer.class).single())
                    .as(name + ": eight cinemas, one block each").isEqualTo(7);
        }
    }

    @Test
    void allSixLoginsConnectAndEachSeesItsOwnCinemas() throws Exception {
        assertThat(desk.passwords()).hasSize(6);
        for (String name : desk.passwords().keySet()) {
            try (Connection connection = logins.open(name)) {
                assertThat(connection.getMetaData().getUserName()).isEqualTo("desk_" + name);
            }
        }
        assertThat(seenBy("Edda")).hasSize(8);
        assertThat(seenBy("Piers")).containsExactly("Gull Point", "Ferry Road", "Tidewell", "Lantern Quay");
        assertThat(seenBy("Nell")).containsExactly("Millfold", "Old Granary", "Highcombe", "Nettlebridge");
        for (Login login : Login.values()) {
            assertThat(one(login, "SELECT count(DISTINCT cinema) FROM order_facts", Integer.class))
                    .isEqualTo(login == Login.ALL ? 8 : 4);
        }
    }

    private List<String> seenBy(String name) {
        Sight sight = people.sight(people.find(name).orElseThrow());
        assertThat(sight.all()).as("the names of all cinemas are no secret").hasSize(8);
        return sight.seen().stream().map(Cinema::name).toList();
    }
}
