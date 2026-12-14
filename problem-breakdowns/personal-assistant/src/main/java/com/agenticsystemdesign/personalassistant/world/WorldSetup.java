package com.agenticsystemdesign.personalassistant.world;

import com.agenticsystemdesign.personalassistant.cell.CellProvisioner;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.HexFormat;
import java.security.SecureRandom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Installs the world: the sites (with tables for the next weeks and some flights), and a person's accounts. Installing
 * a person also "connects their accounts": their API tokens and site sessions go into the vault, the way an OAuth flow
 * would leave them. Installing a person again resets their part of the world (events, mail, bookings), which is how a
 * benchmark trial starts clean.
 */
@Component
public class WorldSetup {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String[] RESTAURANTS = {"trattoria-verde.example", "ember-oak.example", "lotus-leaf.example"};

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final WorldClock clock;
    private final CellProvisioner provisioner;

    WorldSetup(JdbcClient jdbc, TransactionTemplate tx, WorldClock clock, CellProvisioner provisioner) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
        this.provisioner = provisioner;
    }

    /** The coming Friday (never today): where the demo's dinner goes. */
    public LocalDate friday() {
        return clock.today().plusDays(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY));
    }

    public LocalDate saturday() {
        return friday().plusDays(1);
    }

    /** The person's cell (provisioned if new) and their accounts, connected and reset. */
    public void install(Persona p) {
        installSites();
        provisioner.provision(p.userId(), p.name(), p.email());
        tx.executeWithoutResult(s -> resetAccounts(p));
    }

    /** Sites, tables and flights; idempotent (a later "today" adds the days it is missing). */
    public void installSites() {
        tx.executeWithoutResult(s -> {
            site("dine-finder.example", "DineFinder", "SEARCH", null, false, "Online",
                    "Search restaurants and flights.");
            site("trattoria-verde.example", "Trattoria Verde", "RESTAURANT", "Italian", true, "Capitol Hill",
                    "A family-run Italian trattoria with fresh pasta and plenty of vegetarian dishes.");
            site("ember-oak.example", "Ember & Oak", "RESTAURANT", "Steakhouse", false, "Downtown",
                    "A wood-fired steakhouse: dry-aged beef, ribs and grilled fish.");
            site("lotus-leaf.example", "Lotus Leaf", "RESTAURANT", "Vegetarian Asian", true, "Fremont",
                    "An all-vegetarian Asian kitchen: dumplings, curries and noodle bowls.");
            site("skylark-air.example", "Skylark Air", "AIRLINE", null, false, "Online",
                    "Flights from Seattle (SEA) to Europe and the East Coast.");
            LocalDate today = clock.today();
            LocalDate friday = friday();
            for (int d = 0; d <= 45; d++) {
                LocalDate day = today.plusDays(d);
                for (String host : RESTAURANTS) {
                    for (String time : Sites.times()) {
                        jdbc.sql("""
                                        insert into world.slots (host, day, time, seats) values (:h, :d, :t, :s)
                                        on conflict do nothing""")
                                .param("h", host).param("d", Date.valueOf(day)).param("t", time)
                                .param("s", seats(host, day, time, friday)).update();
                    }
                }
            }
            for (int d = 28; d <= 34; d++) {
                LocalDate day = today.plusDays(d);
                flight("SK100-" + day, "SEA", "LIS", day, "13:05", "07:50+1", 0, "980.00");
                flight("SK212-" + day, "SEA", "LIS", day, "06:40", "09:15+1", 1, "640.00");
                flight("SK300-" + day, "SEA", "BOS", day, "08:00", "16:30", 0, "320.00");
                flight("SK318-" + day, "SEA", "BOS", day, "11:15", "22:40", 1, "210.00");
            }
        });
    }

    /** Friday is busy: Trattoria Verde has 19:30, 20:00 and 21:00 left; Lotus Leaf only 19:30. */
    private static int seats(String host, LocalDate day, String time, LocalDate friday) {
        if (!day.equals(friday)) {
            return 6;
        }
        return switch (host) {
            case "trattoria-verde.example" -> time.equals("19:30") || time.equals("20:00") || time.equals("21:00")
                    ? 2 : 0;
            case "lotus-leaf.example" -> time.equals("19:30") ? 2 : 0;
            default -> 6;
        };
    }

    private void resetAccounts(Persona p) {
        account(p.email(), p.name());
        jdbc.sql("delete from world.calendar_shares where viewer_email = :e or owner_email = :e")
                .param("e", p.email()).update();
        jdbc.sql("delete from world.calendar_events where owner_email = :e").param("e", p.email()).update();
        jdbc.sql("delete from world.mail_sent where from_email = :e").param("e", p.email()).update();
        jdbc.sql("delete from world.bookings where email = :e").param("e", p.email()).update();
        jdbc.sql("delete from world.api_tokens where email = :e").param("e", p.email()).update();
        jdbc.sql("delete from world.site_sessions where email = :e").param("e", p.email()).update();
        jdbc.sql("delete from vault_credentials where user_id = :u").param("u", p.userId()).update();

        vault(p.userId(), "calendar", token(p.email(), "calendar"));
        vault(p.userId(), "mail", token(p.email(), "mail"));
        for (String host : RESTAURANTS) {
            String cookie = "sess-" + secret();
            jdbc.sql("insert into world.site_sessions (cookie, host, email) values (:c, :h, :e)")
                    .param("c", cookie).param("h", host).param("e", p.email()).update();
            vault(p.userId(), "site:" + host, cookie);
        }

        LocalDate friday = friday();
        event(p.email(), "Work drinks", friday, "17:30", "19:00");
        event(p.email(), "Dentist", friday.plusDays(1), "10:00", "11:00");
        if (p.hasPartner()) {
            account(p.partnerEmail(), p.partnerName());
            jdbc.sql("delete from world.calendar_events where owner_email = :e").param("e", p.partnerEmail()).update();
            event(p.partnerEmail(), "Climbing", friday, "17:00", "19:00");
            jdbc.sql("insert into world.calendar_shares (owner_email, viewer_email) values (:o, :v)")
                    .param("o", p.partnerEmail()).param("v", p.email()).update();
        }
    }

    private void site(String host, String name, String kind, String cuisine, boolean veg, String hood, String desc) {
        jdbc.sql("""
                        insert into world.sites (host, name, kind, cuisine, vegetarian, neighborhood, description)
                        values (:h, :n, :k, :c, :v, :nb, :d)
                        on conflict (host) do update set name = excluded.name, description = excluded.description""")
                .param("h", host).param("n", name).param("k", kind).param("c", cuisine).param("v", veg)
                .param("nb", hood).param("d", desc).update();
    }

    private void flight(String no, String from, String to, LocalDate day, String dep, String arr, int stops,
                        String price) {
        jdbc.sql("""
                        insert into world.flights (flight_no, origin, destination, day, departs, arrives, stops, price_usd)
                        values (:no, :f, :t, :d, :dep, :arr, :s, :p) on conflict do nothing""")
                .param("no", no).param("f", from).param("t", to).param("d", Date.valueOf(day)).param("dep", dep)
                .param("arr", arr).param("s", stops).param("p", new BigDecimal(price)).update();
    }

    private void account(String email, String name) {
        jdbc.sql("insert into world.accounts (email, name) values (:e, :n) on conflict (email) do update set name = :n")
                .param("e", email).param("n", name).update();
    }

    private String token(String email, String provider) {
        String token = provider.substring(0, 3) + "-" + secret();
        jdbc.sql("insert into world.api_tokens (token, email, provider) values (:t, :e, :p)")
                .param("t", token).param("e", email).param("p", provider).update();
        return token;
    }

    private void vault(String userId, String provider, String secret) {
        jdbc.sql("insert into vault_credentials (user_id, provider, secret) values (:u, :p, :s)")
                .param("u", userId).param("p", provider).param("s", secret).update();
    }

    private void event(String owner, String title, LocalDate day, String start, String end) {
        jdbc.sql("""
                        insert into world.calendar_events (event_id, owner_email, title, starts_at, ends_at)
                        values (:id, :o, :t, :s, :e)""")
                .param("id", "ev-" + secret().substring(0, 8)).param("o", owner).param("t", title)
                .param("s", at(day, start)).param("e", at(day, end)).update();
    }

    private static Timestamp at(LocalDate day, String time) {
        Instant instant = day.atTime(LocalTime.parse(time.length() == 4 ? "0" + time : time))
                .toInstant(ZoneOffset.UTC);
        return Timestamp.from(instant);
    }

    private static String secret() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
