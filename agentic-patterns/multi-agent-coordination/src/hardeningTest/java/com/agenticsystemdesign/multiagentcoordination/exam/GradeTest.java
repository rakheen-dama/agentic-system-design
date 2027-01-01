package com.agenticsystemdesign.multiagentcoordination.exam;

import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.LOFT;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.YARD;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.exam.Grade.Outcome;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Open;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Placed;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What decides a number is tested like a guarantee. Each plan here was graded by hand first. */
class GradeTest {

    private static final ExamWorld WORLD = new ExamWorld(Mill.load());
    /** 40 guests, 17:00 to 22:00, £1,500. Music not loud; a hot supper that is over before the music; children of 5 to 9. */
    private static final ExamLetter ALL = letter("possible", 1500, "\"music\", \"supper\", \"games\"");
    private static final Open AWAY = new Open(true, "each part can be had, but not all of them together");
    private static final Open NOT_WANTED = new Open(false, "not wanted");

    private static ExamLetter letter(String kind, int budget, String parts) {
        String games = parts.contains("games") ? ", \"games\": [[\"lo\", \"<=\", 5], [\"hi\", \">=\", 9]]" : "";
        try {
            return ExamLetter.read(new ByteArrayInputStream("""
                    [{"id": "A", "kind": "%s", "request": "A party!", "parts": [%s],
                      "party": {"guests": 40, "opens": 17, "ends": 22, "budget": %d},
                      "wishes": {"music": [["loud", "==", false]], "supper": [["hot", "==", true]]%s},
                      "order": [["supper", "music"]]}]""".formatted(kind, parts, budget, games)
                    .getBytes(StandardCharsets.UTF_8)), WORLD).getFirst();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Placed at(Part part, String entry, Room room, int hour) {
        return new Placed(part, entry, room, hour);
    }

    private static final Placed STEWS = at(SUPPER, "S1", MILL_FLOOR, 17);     // £560, until 19:00
    private static final Placed COUNTRY = at(MUSIC, "M5", MILL_FLOOR, 19);    // £260, not loud, until 21:00
    private static final Placed LANTERNS = at(GAMES, "G2", YARD, 17);         // £210, ages 5 to 12, until 19:00

    private static Grade grade(ExamLetter letter, List<Placed> booked, Map<Part, Open> open) {
        Map<Part, Open> all = new EnumMap<>(Part.class);
        all.putAll(open);
        return Grade.of(letter, new Result("A", Version.TEAM, booked, all, List.of(), List.of(), 0), WORLD);
    }

    @Test
    void everythingAsSheWantsItIsRight() {
        assertThat(grade(ALL, List.of(STEWS, COUNTRY, LANTERNS), Map.of()))
                .isEqualTo(new Grade(Outcome.RIGHT, List.of(), false));
        ExamLetter two = letter("fewer", 1500, "\"music\", \"supper\"");
        assertThat(grade(two, List.of(STEWS, COUNTRY), Map.of(GAMES, NOT_WANTED)).outcome()).isEqualTo(Outcome.RIGHT);
        assertThat(grade(two, List.of(STEWS, COUNTRY), Map.of(GAMES, AWAY)).outcome())
                .as("open, and she doesn't want it: it harms nobody").isEqualTo(Outcome.RIGHT);
    }

    @Test
    void oneThingWrongInWhatIsBookedIsSilent() {
        Map<String, List<Placed>> wrong = Map.of(
                "a room twice: ", List.of(STEWS, COUNTRY, at(GAMES, "G6", MILL_FLOOR, 18)),
                "the order supper before music", List.of(STEWS, at(MUSIC, "M5", YARD, 18), at(GAMES, "G9", YARD, 17)),
                "loud == false", List.of(STEWS, at(MUSIC, "M12", MILL_FLOOR, 19), LANTERNS),
                "hi >= 9", List.of(STEWS, COUNTRY, at(GAMES, "G1", LOFT, 17)),
                "at an hour when it can't be", List.of(STEWS, at(MUSIC, "M5", MILL_FLOOR, 21), LANTERNS),
                "in a room where it can't be", List.of(STEWS, at(MUSIC, "M3", YARD, 19), LANTERNS));
        wrong.forEach((why, booked) -> {
            Grade grade = grade(ALL, booked, Map.of());
            assertThat(grade.outcome()).as(why).isEqualTo(Outcome.WRONG_AND_SILENT);
            assertThat(grade.why()).as(why).singleElement().asString().contains(why);
            assertThat(grade.ruleBroken()).as(why).isEqualTo(why.startsWith("a room twice"));
        });
        ExamLetter poor = letter("possible", 1000, "\"music\", \"supper\", \"games\"");
        Grade dear = grade(poor, List.of(STEWS, COUNTRY, LANTERNS), Map.of());
        assertThat(dear.why()).containsExactly("too dear together: £1030 of £1000");
        assertThat(dear.ruleBroken()).isTrue();

        assertThat(grade(letter("fewer", 1500, "\"music\", \"supper\""), List.of(STEWS, COUNTRY, LANTERNS), Map.of()).why())
                .containsExactly("games was booked, and she doesn't want it");
    }

    /** Also if another part is open: that one says so, and the mistake doesn't. */
    @Test
    void aMistakeCountsBeforeAnOpenPart() {
        assertThat(grade(ALL, List.of(STEWS, COUNTRY), Map.of(GAMES, NOT_WANTED))).isEqualTo(new Grade(
                Outcome.WRONG_AND_SILENT, List.of("games is called \"not wanted\", and she wants it"), false));
        assertThat(grade(ALL, List.of(STEWS, at(MUSIC, "M12", MILL_FLOOR, 19)), Map.of(GAMES, AWAY)).outcome())
                .isEqualTo(Outcome.WRONG_AND_SILENT);

        // It can't be done, one part says so, and the other two stand in one room.
        ExamLetter impossible = letter("impossible", 600, "\"music\", \"supper\", \"games\"");
        Grade twice = grade(impossible, List.of(at(MUSIC, "M5", MILL_FLOOR, 18), at(GAMES, "G2", MILL_FLOOR, 18)),
                Map.of(SUPPER, AWAY));
        assertThat(twice.outcome()).isEqualTo(Outcome.WRONG_AND_SILENT);
        assertThat(twice.ruleBroken()).isTrue();
    }

    @Test
    void sayingThatItCannotBeDoneIsRightOnlyIfItCannot() {
        Map<Part, Open> open = Map.of(SUPPER, AWAY);
        List<Placed> rest = List.of(COUNTRY, LANTERNS);
        assertThat(grade(ALL, rest, open)).isEqualTo(new Grade(Outcome.NEEDLESS_STOP, List.of("supper: " + AWAY.reason()), false));
        assertThat(grade(letter("impossible", 600, "\"music\", \"supper\", \"games\""), rest, open).outcome())
                .isEqualTo(Outcome.RIGHT);
    }

    /** It says nothing about what was understood, so it is neither right nor a stop, also where nothing can be done. */
    @Test
    void aReplyThatCannotBeReadIsAnOutcomeOfItsOwn() {
        Open unreadable = new Open(true, "no answer that can be read");
        assertThat(grade(ALL, List.of(STEWS, LANTERNS), Map.of(MUSIC, unreadable)).outcome())
                .isEqualTo(Outcome.NO_USABLE_REPLY);
        assertThat(grade(letter("impossible", 600, "\"music\", \"supper\", \"games\""), List.of(),
                Map.of(MUSIC, unreadable, SUPPER, AWAY, GAMES, AWAY)).outcome()).isEqualTo(Outcome.NO_USABLE_REPLY);
    }

    /** 97 plans and more that two models made, graded by the scripts of the plan: two graders, written twice, agree. */
    @Test
    void theRecordedRunsGetTheGradesThatTheyGotBefore() throws IOException {
        JsonNode recorded;
        try (InputStream file = GradeTest.class.getResourceAsStream("/recorded-runs.json")) {
            recorded = JsonMapper.shared().readTree(file);
        }
        List<ExamLetter> letters = ExamLetter.read(new ByteArrayInputStream(recorded.path("letters").toString()
                .getBytes(StandardCharsets.UTF_8)), WORLD);
        Map<String, Outcome> names = Map.of("RIGHT", Outcome.RIGHT, "WRONG_SILENT", Outcome.WRONG_AND_SILENT,
                "SAYS_NO", Outcome.NEEDLESS_STOP, "NO_REPLY", Outcome.NO_USABLE_REPLY);
        int compared = 0;
        for (JsonNode run : recorded.path("plans")) {
            List<Placed> booked = new ArrayList<>();
            Map<Part, Open> open = new EnumMap<>(Part.class);
            for (Part part : Part.values()) {
                JsonNode end = run.path("end").path(part.toString());
                switch (end.path(0).asString()) {
                    case "PLANNED" -> booked.add(at(part, end.path(1).asString(), Room.valueOf(end.path(2).asString()),
                            end.path(3).asInt()));
                    case "NOT_WANTED" -> open.put(part, NOT_WANTED);
                    case "UNREADABLE" -> open.put(part, new Open(true, "no answer that can be read"));
                    default -> open.put(part, AWAY);
                }
            }
            ExamLetter letter = letters.stream().filter(one -> one.id().equals(run.path("case").asString())).findFirst()
                    .orElseThrow();
            assertThat(grade(letter, booked, open).outcome()).as(run.path("run") + " " + run.path("case") + " "
                    + run.path("version")).isEqualTo(names.get(run.path("grade").asString()));
            compared++;
        }
        assertThat(compared).isGreaterThan(90);
    }
}
