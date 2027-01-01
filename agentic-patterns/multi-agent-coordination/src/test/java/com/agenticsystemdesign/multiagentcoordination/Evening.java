package com.agenticsystemdesign.multiagentcoordination;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.gateway.Price;
import com.agenticsystemdesign.multiagentcoordination.gateway.Retry;
import com.agenticsystemdesign.multiagentcoordination.gateway.ScriptedModel;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Plans;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tamsin's party, with the real mill and a model that answers from a script. Each agent has replies of its own, and when
 * three think at once, the test says who comes back first: the next one waits until the one before is really done.
 */
public final class Evening {

    public static final Party SIXTY = new Party(60, 17, 22, 2500);
    public static final String LETTER = "It's my parents' ruby wedding: 60 guests, from five until ten, and £2,500 for "
            + "everything. We'd love music to dance to, a hot supper at proper tables, and something for the children, who "
            + "are 5 to 11.";

    public final Mill mill = Mill.load();
    public final ScriptedModel model = new ScriptedModel();
    public final List<String> onTheWay = Collections.synchronizedList(new ArrayList<>());
    public final Sheet sheet;
    public Run run = new Run("test", 1.00, 30);
    private final Map<String, Queue<Function<ModelRequest, String>>> replies = new ConcurrentHashMap<>();
    private final Map<Part, CompletableFuture<Thread>> thinking = new ConcurrentHashMap<>();
    private List<Part> comeBack = List.of();
    private Runnable beforeTheEnd = () -> { };
    private Function<ModelRequest, String> otherwise = request -> {
        throw new AssertionError("nobody expected that " + request.purpose() + " is asked again");
    };

    public Evening() {
        this(LETTER, SIXTY);
    }

    public Evening(String letter, Party party) {
        sheet = new Sheet(new Rules(mill), letter, party) {
            @Override
            public boolean close(Letter planned) {
                Runnable now = beforeTheEnd;
                beforeTheEnd = () -> { };
                now.run();
                return super.close(planned);
            }
        };
        model.respondWith(request -> ScriptedModel.reply(answer(request)));
    }

    /** Who comes back first, when all three are asked at once. */
    public Evening comeBack(Part... order) {
        comeBack = List.of(order);
        comeBack.forEach(part -> thinking.put(part, new CompletableFuture<>()));
        return this;
    }

    public Evening says(Part part, String... texts) {
        Arrays.stream(texts).forEach(text -> does(part.toString(), request -> text));
        return this;
    }

    public Evening readerSays(String... texts) {
        Arrays.stream(texts).forEach(text -> does("reader", request -> text));
        return this;
    }

    /** Something happens while this one thinks. */
    public Evening does(String who, Function<ModelRequest, String> reply) {
        replies.computeIfAbsent(who, any -> new ArrayDeque<>()).add(reply);
        return this;
    }

    /** Who answers when the script has nothing for a request. */
    public Evening otherwise(Function<ModelRequest, String> reply) {
        otherwise = reply;
        return this;
    }

    /** Once: everything is booked, and the plan isn't closed yet. */
    public Evening justBeforeTheEnd(Runnable happens) {
        beforeTheEnd = happens;
        return this;
    }

    private String answer(ModelRequest request) {
        waitForMyTurn(request);
        Queue<Function<ModelRequest, String>> mine = replies.getOrDefault(request.purpose(), new ArrayDeque<>());
        Function<ModelRequest, String> next;
        synchronized (this) {
            next = mine.poll();
        }
        return (next == null ? otherwise : next).apply(request);
    }

    /** Only the first time that it is asked: each thread ends when its answer is handed over. */
    private void waitForMyTurn(ModelRequest request) {
        int place = comeBack.stream().map(Part::toString).toList().indexOf(request.purpose());
        if (place >= 0 && thinking.get(comeBack.get(place)).complete(Thread.currentThread()) && place > 0) {
            try {
                thinking.get(comeBack.get(place - 1)).join().join();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    public Plan plan(Version version) {
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(1, Duration.ZERO, Duration.ZERO));
        return Plans.run(MillConfig.versions(mill, gateway).of(version, run, onTheWay::add), sheet);
    }

    /** What a person at the counter does: the same {@code write} as everybody's. */
    public List<String> byHand(String entry, Room room, int hour) {
        return sheet.write(booking(sheet.read().letter(), entry, room, hour));
    }

    public Booking booking(Letter letter, String entry, Room room, int hour) {
        return new Booking(letter, Arrays.stream(Part.values()).flatMap(part -> mill.entries(part).stream())
                .filter(one -> one.id().equals(entry)).findFirst().orElseThrow(), room, hour, Understood.BY_HAND);
    }

    public List<ModelRequest> asked(Part part) {
        return asked(part.toString());
    }

    public List<ModelRequest> asked(String who) {
        return model.received().stream().filter(request -> request.purpose().equals(who)).toList();
    }

    /** {@code "The Tin Larks MILL_FLOOR 19"}, for each booking. */
    public static List<String> booked(Plan plan) {
        return plan.bookings().stream().map(booking -> booking.entry().name() + " " + booking.room() + " " + booking.start())
                .toList();
    }

    public static void assertClosed(Sheet sheet) {
        assertThat(sheet.write(new Booking(sheet.read().letter(), null, null, 0, null))).containsExactly("the plan is closed");
    }

    // ── Replies as qwen3.5:4b wrote them for this letter (2027-01-01), with other values where a test needs them ──

    public static String music(String choice, String slot, String... other) {
        return with("""
                {"asked": "Music for dancing at a ruby wedding with 60 guests.", "wanted": "YES", "loudness": "ANY",
                 "for_dancing": "YES", "style": "ANY", "no_steps": "ANY", "place": "INDOORS", "choice": "%s", "slot": "%s"}"""
                .formatted(choice, slot), other);
    }

    public static String supper(String choice, String slot, String... other) {
        return with("""
                {"asked": "A hot supper at proper tables for a ruby wedding.", "wanted": "YES", "vegan_dishes": "ANY",
                 "no_nuts": "ANY", "no_gluten": "ANY", "hot": "YES", "at_tables": "YES", "no_steps": "ANY", "place": "ANY",
                 "choice": "%s", "slot": "%s"}""".formatted(choice, slot), other);
    }

    public static String games(String choice, String slot, String... other) {
        return with("""
                {"asked": "Something for the children, who are 5 to 11.", "wanted": "YES", "youngest": 5, "oldest": 11,
                 "quiet": "ANY", "no_steps": "ANY", "place": "ANY", "choice": "%s", "slot": "%s"}"""
                .formatted(choice, slot), other);
    }

    public static String notWanted(Part part) {
        return switch (part) {
            case MUSIC -> music("M1", "MILL_FLOOR 17:00", "wanted", "NO");
            case SUPPER -> supper("S1", "MILL_FLOOR 17:00", "wanted", "NO");
            case GAMES -> games("G2", "YARD 17:00", "wanted", "NO");
        };
    }

    /** The one reader's reply. {@code other}: "supper.no_gluten", "YES", or "order", "games before supper". */
    public static String needs(String... other) {
        String reply = """
                {"order_says": "nothing", "order": [],
                 "music": {"asked": "music to dance to", "wanted": "YES", "loudness": "ANY", "for_dancing": "YES",
                   "style": "ANY", "no_steps": "ANY", "place": "INDOORS"},
                 "supper": {"asked": "a hot supper at proper tables", "wanted": "YES", "vegan_dishes": "ANY",
                   "no_nuts": "ANY", "no_gluten": "ANY", "hot": "YES", "at_tables": "YES", "no_steps": "ANY",
                   "place": "INDOORS"},
                 "games": {"asked": "something for the children, who are 5 to 11", "wanted": "YES", "youngest": 5,
                   "oldest": 11, "quiet": "ANY", "no_steps": "ANY", "place": "OPEN_AIR"}}""";
        for (int i = 0; i < other.length; i += 2) {
            if (other[i].equals("order")) {
                reply = reply.replace("\"order\": []", "\"order\": [\"" + other[i + 1] + "\"]");
                continue;
            }
            String[] path = other[i].split("\\.");
            int from = reply.indexOf('"' + path[0] + "\": {");
            int to = from < 0 ? -1 : reply.indexOf('}', from);
            reply = to < 0 ? with(reply, other[i], other[i + 1])
                    : reply.substring(0, from) + with(reply.substring(from, to), path[1], other[i + 1]) + reply.substring(to);
        }
        return reply;
    }

    private static String with(String reply, String... other) {
        for (int i = 0; i < other.length; i += 2) {
            String value = other[i + 1];
            String changed = reply.replaceFirst("\"" + other[i] + "\": (\"[^\"]*\"|\\d+)", "\"" + other[i] + "\": "
                    + (value.matches("\\d+") ? value : '"' + value + '"'));
            assertThat(changed).as("%s in %s", other[i], reply).isNotEqualTo(reply);
            reply = changed;
        }
        return reply;
    }

    /** The whole text that a request holds. */
    public static String text(ModelRequest request) {
        return request.messages().stream().map(message -> message.content()).collect(Collectors.joining("\n"));
    }
}
