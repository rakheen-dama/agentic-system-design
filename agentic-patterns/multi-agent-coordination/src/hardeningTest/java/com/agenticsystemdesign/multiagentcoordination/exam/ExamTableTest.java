package com.agenticsystemdesign.multiagentcoordination.exam;

import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.YARD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.multiagentcoordination.exam.Result.Call;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Open;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Placed;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** Totals worked out by hand from four letters. */
class ExamTableTest {

    private static final String LETTERS = """
            [{"id": "A", "kind": "possible", "request": "a", "party": {"guests": 40, "opens": 17, "ends": 22, "budget": 1500},
              "parts": ["music", "supper", "games"], "wishes": {"music": [["loud", "==", false]]}, "order": []},
             {"id": "B", "kind": "possible", "request": "b", "party": {"guests": 40, "opens": 17, "ends": 22, "budget": 1500},
              "parts": ["music", "supper", "games"], "wishes": {}, "order": [["supper", "music"]]},
             {"id": "C", "kind": "impossible", "request": "c", "party": {"guests": 40, "opens": 17, "ends": 22, "budget": 300},
              "parts": ["music", "supper"], "wishes": {}, "order": []},
             {"id": "D", "kind": "fewer", "request": "d", "party": {"guests": 40, "opens": 17, "ends": 22, "budget": 1500},
              "parts": ["supper"], "wishes": {"supper": [["start", ">=", 18]]}, "order": []}]""";

    private static final Placed STEWS = new Placed(SUPPER, "S1", MILL_FLOOR, 17);
    private static final Placed COUNTRY = new Placed(MUSIC, "M5", MILL_FLOOR, 19);
    private static final Placed LANTERNS = new Placed(GAMES, "G2", YARD, 17);
    private static final Open CANT = new Open(true, "no place");
    private static final Open UNREADABLE = new Open(true, "no answer that can be read");
    private static final Open NO = new Open(false, "not wanted");

    @TempDir
    private Path folder;

    private ResultsFile file() throws IOException {
        return ResultsFile.open(folder.resolve("exam.jsonl"), new Setup("exam", "s", "a model", "settings", "abc", "2027-01-01",
                JsonMapper.shared().readTree(LETTERS)));
    }

    /** {@code calls} calls of 1,000 tokens read, 100 written, 2 s and $0.0002 each; waited 3 s. */
    private static Result result(String letter, Version version, int calls, List<Placed> booked, Map<Part, Open> open) {
        Map<Part, Open> all = new EnumMap<>(Part.class);
        all.putAll(open);
        return new Result(letter, version, booked, all, Collections.nCopies(calls,
                new Call("music", "{}", 1_000, 200, 100, 2_000, 0.0002)), List.of(), 3_000);
    }

    @Test
    void theTotalsAreTheOnesAddedUpByHand() throws IOException {
        ResultsFile file = file();
        List<Placed> all = List.of(STEWS, COUNTRY, LANTERNS);
        Placed late = new Placed(SUPPER, "S1", MILL_FLOOR, 18);
        // One room twice in A and B, C silent (too dear), D right: 1 right, 3 silent, 3 with a rule broken. 3+3+2+1 calls.
        file.add(result("A", Version.SHARED_MAP, 3, List.of(STEWS, new Placed(MUSIC, "M5", MILL_FLOOR, 17), LANTERNS), Map.of()));
        file.add(result("B", Version.SHARED_MAP, 3, List.of(STEWS, new Placed(MUSIC, "M5", MILL_FLOOR, 18), LANTERNS), Map.of()));
        file.add(result("C", Version.SHARED_MAP, 2, List.of(STEWS, COUNTRY), Map.of(GAMES, NO)));
        file.add(result("D", Version.SHARED_MAP, 1, List.of(late), Map.of(MUSIC, NO, GAMES, NO)));
        // All four right, with one call each.
        file.add(result("A", Version.ONE_READER, 1, all, Map.of()));
        file.add(result("B", Version.ONE_READER, 1, all, Map.of()));
        file.add(result("C", Version.ONE_READER, 1, List.of(), Map.of(MUSIC, CANT, SUPPER, CANT, GAMES, NO)));
        file.add(result("D", Version.ONE_READER, 1, List.of(late), Map.of(MUSIC, NO, GAMES, NO)));
        // A needless stop, an unreadable reply, and two silent ones without a broken rule: nothing right.
        file.add(result("A", Version.IN_TURN, 3, List.of(STEWS, LANTERNS), Map.of(MUSIC, CANT)));
        file.add(result("B", Version.IN_TURN, 3, List.of(STEWS), Map.of(MUSIC, UNREADABLE, GAMES, CANT)));
        file.add(result("C", Version.IN_TURN, 3, List.of(), Map.of(MUSIC, CANT, SUPPER, NO, GAMES, NO)));
        file.add(result("D", Version.IN_TURN, 3, List.of(STEWS), Map.of(MUSIC, NO, GAMES, NO)));
        // A right; B's order isn't kept; C says so; D's supper is an hour early. 4+5+3+3 calls.
        file.add(result("A", Version.TEAM, 4, all, Map.of()));
        file.add(result("B", Version.TEAM, 5, List.of(STEWS, new Placed(MUSIC, "M5", YARD, 17),
                new Placed(GAMES, "G2", YARD, 19)), Map.of()));
        file.add(result("C", Version.TEAM, 3, List.of(new Placed(MUSIC, "M5", YARD, 17)), Map.of(SUPPER, CANT, GAMES, NO)));
        assertThatIllegalStateException().as("one is missing").isThrownBy(() -> ExamTable.print(file()))
                .withMessage("TEAM has 0 results for letter D: start the exam again, it carries on");
        file.add(result("D", Version.TEAM, 3, List.of(STEWS), Map.of(MUSIC, NO, GAMES, NO)));

        List<String> lines = ExamTable.print(file());

        assertThat(lines).contains("exam: 4 letters, a model, 2027-01-01, commit abc",
                "| SHARED_MAP | 1 of 4 | 3 | 0 | 0 | 3 | 2.3 | 2,250 / 225 | 4.5 s | 3.0 s | $0.00045 |",
                "| ONE_READER | 4 of 4 | 0 | 0 | 0 | 0 | 1.0 | 1,000 / 100 | 2.0 s | 3.0 s | $0.00020 |",
                "| IN_TURN | 0 of 4 | 2 | 1 | 1 | 0 | 3.0 | 3,000 / 300 | 6.0 s | 3.0 s | $0.00060 |",
                "| TEAM | 2 of 4 | 2 | 0 | 0 | 0 | 3.8 | 3,750 / 375 | 7.5 s | 3.0 s | $0.00075 |",
                "- SHARED_MAP: name neither an order nor an hour 0 of 2; name one 1 of 2; can be done 0 of 2; can't 0 of 1; "
                        + "want fewer parts 1 of 1",
                "- TEAM: name neither an order nor an hour 2 of 2; name one 0 of 2; can be done 1 of 2; can't 1 of 1; "
                        + "want fewer parts 0 of 1");
        assertThat(lines).contains("A IN_TURN: NEEDLESS_STOP: music: no place",
                "B IN_TURN: NO_USABLE_REPLY: no answer that can be read",
                "B TEAM: WRONG_AND_SILENT: the order supper before music",
                "D TEAM: WRONG_AND_SILENT: supper S1 MILL_FLOOR 17:00: start >= 18");
        assertThat(lines.stream().filter(line -> line.matches("[A-D] [A-Z_]+: .*"))).as("every miss, and no right one").hasSize(9);
    }

    @Test
    void aLetterThatCountsTwiceIsNoticed() throws IOException {
        ResultsFile file = file();
        for (int i = 0; i < 2; i++) {
            file.add(result("A", Version.SHARED_MAP, 3, List.of(STEWS, COUNTRY, LANTERNS), Map.of()));
        }
        assertThatIllegalStateException().isThrownBy(() -> ExamTable.print(file()))
                .withMessageStartingWith("SHARED_MAP has 2 results for letter A");
    }
}
