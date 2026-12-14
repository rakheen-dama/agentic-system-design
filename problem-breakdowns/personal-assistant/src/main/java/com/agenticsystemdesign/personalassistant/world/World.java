package com.agenticsystemdesign.personalassistant.world;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 13: the third parties the assistant acts on, in-process. Each call takes the credential a real API would
 * (a bearer token, a session cookie) and checks it, so only the holder of the vault (the broker) can do anything as
 * the user. What each provider can promise is part of the lesson:
 * <ul>
 *   <li><b>calendar</b>: honours an idempotency key for {@code agent.world.calendar-key-retention}, then forgets it;
 *       events can be listed (a strong read-back);</li>
 *   <li><b>mail</b>: no idempotency key: every send is a new message. The sent folder is searchable by the
 *       Message-ID the sender chose, but search can lag (an eventual read-back);</li>
 *   <li><b>sites</b> ({@link Sites}): a booking form, no key; "my bookings" lists the account's bookings.</li>
 * </ul>
 * Times are UTC throughout; the world's "today" is pinned by {@code agent.world.today} for the demo and the tests.
 */
@Component
public class World {

    public record CalendarEvent(String eventId, String title, Instant start, Instant end, List<String> attendees) { }

    public record Busy(Instant start, Instant end) { }

    public record NewEvent(String title, Instant start, Instant end, List<String> attendees) { }

    /** @param messageId chosen by the sender (the broker uses the action's idempotency key) */
    public record OutgoingMail(String messageId, String to, String subject, String body) { }

    public record SentMail(String messageId, String from, String to, String subject, String body, Instant sentAt) { }

    public record Page(int status, String html) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;
    private final WorldFaults faults;
    private final Sites sites;
    private final Clock clock;
    private final WorldClock worldClock;
    private final Duration keyRetention;

    World(JdbcClient jdbc, WorldFaults faults, Sites sites, WorldClock worldClock, AgentProperties properties) {
        this.jdbc = jdbc;
        this.faults = faults;
        this.sites = sites;
        this.clock = worldClock.clock();
        this.worldClock = worldClock;
        this.keyRetention = properties.world().calendarKeyRetention();
    }

    /** The world's date: pinned, or today in UTC. */
    public LocalDate today() {
        return worldClock.today();
    }

    public Clock clock() {
        return clock;
    }

    /** How long the calendar API keeps an idempotency key (the executor needs to know: RecoveryPlan). */
    public Duration calendarKeyRetention() {
        return keyRetention;
    }

    // ── Calendar API ────────────────────────────────────────────────────────────────────────────────────────────

    public List<CalendarEvent> events(String token, Instant from, Instant to) {
        String email = holder(token, "calendar");
        return eventsOf(email, from, to);
    }

    /** {@code person}: a name or email of an account that shares its free/busy times with the token's holder. */
    public List<Busy> freeBusy(String token, String person, Instant from, Instant to) {
        String viewer = holder(token, "calendar");
        String owner = jdbc.sql("""
                        select a.email from world.calendar_shares s join world.accounts a on a.email = s.owner_email
                        where s.viewer_email = :v
                          and (lower(a.email) = lower(:p) or lower(a.name) = lower(:p)
                               or lower(split_part(a.name, ' ', 1)) = lower(:p))""")
                .param("v", viewer).param("p", person.trim()).query(String.class).optional()
                .orElseThrow(() -> new WorldException(WorldException.Kind.BAD_REQUEST,
                        person + " doesn't share a calendar with you"));
        return eventsOf(owner, from, to).stream().map(e -> new Busy(e.start(), e.end())).toList();
    }

    /** Creates an event; the same key within the retention window returns the first event instead. */
    public CalendarEvent createEvent(String token, NewEvent event, String idempotencyKey) {
        String email = holder(token, "calendar");
        if (idempotencyKey != null) {
            var known = jdbc.sql("""
                            select event_id from world.idempotency_keys where key = :k and created_at > :since""")
                    .param("k", idempotencyKey).param("since", Timestamp.from(clock.instant().minus(keyRetention)))
                    .query(String.class).optional();
            if (known.isPresent()) {
                return event(known.get());
            }
        }
        String id = "ev-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql("""
                        insert into world.calendar_events (event_id, owner_email, title, starts_at, ends_at, attendees)
                        values (:id, :o, :t, :s, :e, cast(:a as jsonb))""")
                .param("id", id).param("o", email).param("t", event.title())
                .param("s", Timestamp.from(event.start())).param("e", Timestamp.from(event.end()))
                .param("a", JSON.writeValueAsString(event.attendees())).update();
        if (idempotencyKey != null) {
            jdbc.sql("""
                            insert into world.idempotency_keys (key, event_id, created_at) values (:k, :e, :at)
                            on conflict (key) do update set event_id = excluded.event_id, created_at = excluded.created_at""")
                    .param("k", idempotencyKey).param("e", id).param("at", Timestamp.from(clock.instant())).update();
        }
        if (faults.takeLostResponse(WorldFaults.Op.CREATE_EVENT)) {
            throw new WorldException(WorldException.Kind.LOST_RESPONSE, "calendar: timed out waiting for a response");
        }
        return event(id);
    }

    /** Events of the holder with this title starting at {@code start}: the read-back once a key has expired. */
    public List<CalendarEvent> findEvents(String token, String title, Instant start) {
        String email = holder(token, "calendar");
        return jdbc.sql("""
                        select * from world.calendar_events
                        where owner_email = :o and title = :t and starts_at = :s order by created_at""")
                .param("o", email).param("t", title).param("s", Timestamp.from(start)).query(this::eventRow).list();
    }

    // ── Mail API ────────────────────────────────────────────────────────────────────────────────────────────────

    /** Sends a message. No idempotency key: the same message sent twice arrives twice. */
    public SentMail send(String token, OutgoingMail mail) {
        String from = holder(token, "mail");
        String messageId = mail.messageId() + "#" + UUID.randomUUID().toString().substring(0, 4); // each send is new
        jdbc.sql("""
                        insert into world.mail_sent (message_id, from_email, to_email, subject, body, sent_at)
                        values (:id, :f, :t, :s, :b, :at)""")
                .param("id", messageId).param("f", from).param("t", mail.to()).param("s", mail.subject())
                .param("b", mail.body()).param("at", Timestamp.from(clock.instant())).update();
        if (faults.takeLostResponse(WorldFaults.Op.SEND_MAIL)) {
            throw new WorldException(WorldException.Kind.LOST_RESPONSE, "mail: timed out waiting for a response");
        }
        return sentRows("message_id = :id", Map.of("id", messageId)).getFirst();
    }

    /**
     * The holder's sent messages carrying {@code messageId} (the header the sender chose). Eventually consistent: with
     * {@link WorldFaults#sentFolderLag} on, new messages don't show yet.
     */
    public List<SentMail> sentWithMessageId(String token, String messageId) {
        String from = holder(token, "mail");
        if (faults.sentFolderLag()) {
            return List.of();
        }
        return sentRows("from_email = :f and split_part(message_id, '#', 1) = :id", Map.of("f", from, "id", messageId));
    }

    // ── Websites ────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * A request to a site: {@code url} is absolute ({@code https://host/path?query}); {@code sessionCookie} is the
     * site's login for the user, or null for an anonymous visit.
     */
    public Page fetch(String method, String url, Map<String, String> form, String sessionCookie) {
        return sites.handle(method, url, form, sessionCookie);
    }

    // ── For graders, the demo and the tests (not a provider API) ─────────────────────────────────────────────

    public List<CalendarEvent> eventsOf(String email) {
        return jdbc.sql("select * from world.calendar_events where owner_email = :o order by starts_at")
                .param("o", email).query(this::eventRow).list();
    }

    public List<SentMail> mailFrom(String email) {
        return sentRows("from_email = :f", Map.of("f", email));
    }

    public List<Sites.Booking> bookingsOf(String email) {
        return sites.bookingsOf(email);
    }

    // ── Internals ───────────────────────────────────────────────────────────────────────────────────────────────

    private String holder(String token, String provider) {
        if (token == null) {
            throw new WorldException(WorldException.Kind.UNAUTHORIZED, provider + ": no credential");
        }
        return jdbc.sql("select email from world.api_tokens where token = :t and provider = :p")
                .param("t", token).param("p", provider).query(String.class).optional()
                .orElseThrow(() -> new WorldException(WorldException.Kind.UNAUTHORIZED, provider + ": bad token"));
    }

    private List<CalendarEvent> eventsOf(String email, Instant from, Instant to) {
        return jdbc.sql("""
                        select * from world.calendar_events
                        where owner_email = :o and starts_at < :to and ends_at > :from order by starts_at""")
                .param("o", email).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query(this::eventRow).list();
    }

    private CalendarEvent event(String id) {
        return jdbc.sql("select * from world.calendar_events where event_id = :id").param("id", id)
                .query(this::eventRow).single();
    }

    private CalendarEvent eventRow(ResultSet rs, int n) throws SQLException {
        return new CalendarEvent(rs.getString("event_id"), rs.getString("title"),
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                Arrays.asList(JSON.readValue(rs.getString("attendees"), String[].class)));
    }

    private List<SentMail> sentRows(String where, Map<String, ?> params) {
        return jdbc.sql("select * from world.mail_sent where " + where + " order by sent_at").params(params)
                .query((rs, n) -> new SentMail(rs.getString("message_id"), rs.getString("from_email"),
                        rs.getString("to_email"), rs.getString("subject"), rs.getString("body"),
                        rs.getTimestamp("sent_at").toInstant()))
                .list();
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
