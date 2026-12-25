package com.agenticsystemdesign.dataanalystagent.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The agreed figures once more, in SQL over the tills' tables that shares nothing with the compiler: one row per order,
 * one per ticket, one per open day, each summed in a query of its own.
 */
public final class ByHand {

    private static final String BUSINESS_DAY = "(o.paid_at - interval '6 hours')::date";

    /** Tables of the test's own, so that hundreds of questions don't add up the tills' tables again each time. */
    private static final String SETUP = """
            DROP SCHEMA IF EXISTS by_hand CASCADE;
            CREATE SCHEMA by_hand;
            CREATE TABLE by_hand.one_order AS
              SELECT c.name AS cinema, c.region, %1$s AS day, coalesce(t.money, 0) AS tickets, coalesce(t.seats, 0) AS seats,
                     coalesce(s.money, 0) AS snacks, o.booking_fee AS fees, coalesce(r.money, 0) AS refunds
              FROM till.orders o JOIN till.cinemas c ON c.id = o.cinema_id
              LEFT JOIN (SELECT order_id, sum(price) AS money, count(*) AS seats FROM till.tickets GROUP BY 1) t ON t.order_id = o.id
              LEFT JOIN (SELECT order_id, sum(amount) AS money FROM till.snacks GROUP BY 1) s ON s.order_id = o.id
              LEFT JOIN (SELECT order_id, sum(amount) AS money FROM till.refunds GROUP BY 1) r ON r.order_id = o.id;
            CREATE TABLE by_hand.one_ticket AS
              SELECT c.name AS cinema, c.region, %1$s AS day, f.title AS film, t.price
              FROM till.tickets t JOIN till.orders o ON o.id = t.order_id JOIN till.cinemas c ON c.id = o.cinema_id
              JOIN till.screenings s ON s.id = t.screening_id JOIN till.films f ON f.id = s.film_id;
            CREATE TABLE by_hand.open_day AS
              SELECT c.name AS cinema, c.region, d::date AS day
              FROM till.cinemas c CROSS JOIN generate_series('2026-01-02'::timestamp, '2026-04-13', '1 day') d
              WHERE NOT (c.name = 'Lantern Quay' AND d::date BETWEEN '2026-03-09' AND '2026-03-29');
            """.formatted(BUSINESS_DAY);

    private static final Map<String, String> PER_ORDER = Map.of(
            "takings", "sum(tickets + snacks + fees - refunds)", "box_office", "sum(tickets)",
            "snack_sales", "sum(snacks)", "booking_fees", "sum(fees)", "refunds", "sum(refunds)",
            "tickets_sold", "sum(seats)", "orders", "count(*)",
            "average_ticket_price", "round(sum(tickets) / sum(seats), 2)",
            "snacks_per_ticket", "round(sum(snacks) / sum(seats), 2)");
    private static final Map<String, String> PER_TICKET = Map.of("box_office", "sum(price)",
            "tickets_sold", "count(*)", "average_ticket_price", "round(avg(price), 2)");

    private ByHand() { }

    public static void setUp(JdbcClient superuser) {
        superuser.sql(SETUP).update();
    }

    public static void remove(JdbcClient superuser) {
        superuser.sql("DROP SCHEMA by_hand CASCADE").update();
    }

    /** One figure per key. A row without a key, and the only row of an answer without a split, is "all". */
    public static Map<String, BigDecimal> figures(JdbcClient database, String sql) {
        Map<String, BigDecimal> figures = new LinkedHashMap<>();
        database.sql(sql).query((row, number) -> {
            int columns = row.getMetaData().getColumnCount();
            String key = columns == 1 ? null : row.getString(1);
            assertThat(figures).as("one row for each key").doesNotContainKey(key == null ? "all" : key);
            return figures.put(key == null ? "all" : key, row.getBigDecimal(columns));
        }).list();
        return figures;
    }

    /** @return SQL for one row per key, or one row with the key "all"; a key without any sales is missing */
    public static String sql(String figure, String place, String film, Split split, Period period) {
        String key = switch (split) {
            case NONE -> "'all'";
            case CINEMA -> "cinema";
            case REGION -> "region";
            case FILM -> "film";
            case DAY -> "to_char(day, 'YYYY-MM-DD')";
            case WEEK -> "to_char(day - (extract(isodow FROM day)::int - 1), 'YYYY-MM-DD')";
            case MONTH -> "to_char(day, 'YYYY-MM')";
        };
        String where = " WHERE day >= '%s' AND day <= '%s'".formatted(period.from(), period.to())
                + (place == null ? "" : " AND '%s' IN (cinema, region)".formatted(place))
                + (film == null ? "" : " AND film = '%s'".formatted(film)) + " GROUP BY 1";
        if (figure.equals("takings_per_open_day")) {
            return "SELECT key, round(money / days, 2) FROM (SELECT " + key + " AS key, " + PER_ORDER.get("takings")
                    + " AS money FROM by_hand.one_order" + where + ") m JOIN (SELECT " + key
                    + " AS key, count(*) AS days FROM by_hand.open_day" + where + ") d USING (key)";
        }
        boolean byFilm = film != null || split == Split.FILM;
        return "SELECT " + key + ", " + (byFilm ? PER_TICKET.get(figure) + " FROM by_hand.one_ticket"
                : PER_ORDER.get(figure) + " FROM by_hand.one_order") + where;
    }
}
