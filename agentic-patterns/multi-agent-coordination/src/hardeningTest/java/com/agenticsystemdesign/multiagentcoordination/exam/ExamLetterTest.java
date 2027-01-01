package com.agenticsystemdesign.multiagentcoordination.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** A wrong key would hide a difference between the versions, so the file is refused whole before any model is asked. */
class ExamLetterTest {

    private static final ExamWorld WORLD = new ExamWorld(Mill.load());
    private static final String GOOD = """
            [{"id": "A", "kind": "possible", "request": "A party!",
              "party": {"guests": 40, "opens": 17, "ends": 22, "budget": 2000},
              "parts": ["music", "supper", "games"],
              "wishes": {"music": [["style", "in", ["folk", "jazz"]], ["loud", "==", false]], "supper": [["start", ">=", 18]],
                         "games": [["lo", "<=", 5], ["hi", ">=", 9], ["room", "!=", "LOFT"]]},
              "order": [["supper", "music"]]}]""";

    private static List<ExamLetter> read(String file) throws IOException {
        return ExamLetter.read(new ByteArrayInputStream(file.getBytes(StandardCharsets.UTF_8)), WORLD);
    }

    @Test
    void aGoodLetterIsRead() throws IOException {
        ExamLetter letter = read(GOOD).getFirst();
        assertThat(letter.namesAnOrderAnHourOrAPrice()).isTrue();
        assertThat(letter.namesAnHour()).isTrue();
        String none = GOOD.replace("\"order\": [[\"supper\", \"music\"]]", "\"order\": []");
        for (String[] wish : new String[][] {{"start", "18", "hour"}, {"end", "20", "hour"}, {"cost", "300", "price"},
                {"room", "\"YARD\"", ""}}) {
            ExamLetter one = read(none.replace("[\"start\", \">=\", 18]", "[\"%s\", \"%s\", %s]".formatted(wish[0],
                    wish[0].equals("room") ? "==" : ">=", wish[1]))).getFirst();
            assertThat(one.namesAnHour()).as(wish[0]).isEqualTo(wish[2].equals("hour"));
            assertThat(one.namesAnOrderAnHourOrAPrice()).as(wish[0]).isEqualTo(!wish[2].isEmpty());
        }
        assertThat(read(GOOD.replace("A party!", "x".repeat(1_500)))).hasSize(1);
    }

    /** Each line makes one mistake. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            "id": "A"                      | "id": ""                            | has no id
            "kind": "possible"             | "kind": "fewer"                     | it is possible
            "kind": "possible"             | "kind": "impossible"                | it is possible
            "budget": 2000                 | "budget": 500                       | it is impossible
            "budget": 2000                 | "budget": "2000"                    | budget is no whole number
            "guests": 40                   | "guests": 40.5                      | guests is no whole number
            "ends": 22                     | "ends": 24                          | a party has guests
            "request": "A party!"          | "request": " "                      | would refuse its text
            "request": "A party!",         |                                     | not an object with exactly
            "order": [["supper", "music"]] | "ordre": []                         | not an object with exactly
            "order": [["supper", "music"]] | "order": [["supper", "supper"]]     | no order between two parts
            "order": [["supper", "music"]] | "order": [["supper", "tea"]]        | no order between two parts
            "order": [["supper", "music"]] | "order": [["supper"]]               | no order between two parts
            "parts": ["music", "supper", "games"] | "parts": ["music", "supper"] | a part that she doesn't want
            "parts": ["music", "supper", "games"] | "parts": ["music", "music", "supper", "games"] | its parts are
            "parts": ["music", "supper", "games"] | "parts": []                  | its parts are
            ["loud", "==", false]          | ["loudness", "==", false]           | no wish of music
            ["loud", "==", false]          | ["loud", "==", "no"]                | no wish of music
            ["loud", "==", false]          | ["loud", "<=", false]               | no wish of music
            ["loud", "==", false]          | ["loud", "is", false]               | no wish of music
            ["loud", "==", false]          | ["loud", false]                     | has a field, an operator and a value
            ["folk", "jazz"]               | ["folk", "rock"]                    | no wish of music
            ["folk", "jazz"]               | []                                  | no wish of music
            ["folk", "jazz"]               | "folk"                              | no wish of music
            ["start", ">=", 18]            | ["start", ">=", "18:00"]            | no wish of supper
            "LOFT"                         | "CELLAR"                            | no wish of games
            ["start", ">=", 18]            | ["start", ">=", 5000000000]         | no wish of supper
            ["start", ">=", 18]            | ["start", ">=", 18.0]               | no wish of supper
            [["start", ">=", 18]]          | "start >= 18"                       | no list: "start >= 18"
            [["start", ">=", 18]]          | null                                | no list: null
            [["start", ">=", 18]]          | ["start", ">=", 18]                 | no list: "start"
            ["start", ">=", 18]            | {"field": "start", "operator": ">=", "value": 18} | no list
            [["supper", "music"]]          | "supper before music"               | no list: "supper before music"
            [["supper", "music"]]          | {}                                  | no list: {}
            [["supper", "music"]]          | null                                | no list: null
            [["supper", "music"]]          | ["supper", "music"]                 | no list: "supper"
            [["supper", "music"]]          | [["supper", "music", "games"]]      | no order between two parts
            "id": "A"                      | "id": "A", "orders": []             | not an object with exactly
            "guests": 40                   | "guests": 40, "children": 7         | not an object with exactly
            "guests": 40, "opens": 17      | "opens": 17                         | not an object with exactly
            "id": "A"                      | "id": 7                             | no text: 7
            "request": "A party!"          | "request": null                     | no text: null
            "kind": "possible"             | "kind": "Possible"                  | it is possible
            ["lo", "<=", 5]                | ["lo", ">=", 5]                     | no wish of games
            ["hi", ">=", 9]                | ["hi", "<=", 9]                     | no wish of games
            ["lo", "<=", 5]                | ["lo", "==", 5]                     | no wish of games
            ["lo", "<=", 5]                | ["lo", "<=", 12]                    | youngest and the oldest
            ["lo", "<=", 5],               |                                     | youngest and the oldest
            ["hi", ">=", 9],               | ["hi", ">=", 9], ["hi", ">=", 11],  | youngest and the oldest
            """)
    void oneMistakeRefusesTheWholeFile(String right, String wrong, String says) {
        assertThat(GOOD).contains(right);
        assertThatIllegalArgumentException().isThrownBy(() -> read(GOOD.replace(right, wrong == null ? "" : wrong)))
                .withMessageStartingWith("letter '").withMessageContaining(says);
    }

    @Test
    void aFileThatIsNoListOfLettersIsRefused() {
        String wishes = GOOD.substring(GOOD.indexOf("\"wishes\": ") + 10, GOOD.indexOf("\"order\"")).strip();
        for (String wrong : List.of("", "[]", "null", "{}", "{\"letters\": " + GOOD + "}", GOOD + " [{\"id\": \"B\"}]",
                GOOD.replace(wishes, "[[\"loud\", \"==\", false]],"),
                GOOD.replace("\"id\": \"A\"", "\"id\": \"A\", \"order\": []"),
                GOOD.replace("\"games\": [[", "\"supper\": [], \"games\": [["),
                GOOD.replace("A party!", "x".repeat(1_501)))) {
            assertThatIllegalArgumentException().as(wrong).isThrownBy(() -> read(wrong)).withMessageContaining("letter");
        }
    }

    /** What the sheet asks for: the table is split by it. */
    @Test
    void theExamsLettersHaveTheMixOfTheSheet() {
        assertThatCode(() -> ExamLetter.requireTheMix(mix(14, 5, 5, 6, 2))).doesNotThrowAnyException();
        for (int[] wrong : new int[][] {{13, 6, 5, 6, 2}, {14, 5, 4, 6, 2}, {14, 5, 5, 5, 2}, {14, 5, 5, 6, 1}, {3, 0, 0, 3, 3}}) {
            assertThatIllegalArgumentException().as(Arrays.toString(wrong)).isThrownBy(() -> ExamLetter.requireTheMix(
                    mix(wrong[0], wrong[1], wrong[2], wrong[3], wrong[4]))).withMessageStartingWith("not the mix");
        }
    }

    private static List<ExamLetter> mix(int possible, int impossible, int fewer, int orders, int hours) {
        List<ExamLetter> letters = new ArrayList<>();
        for (int i = 0; i < possible + impossible + fewer; i++) {
            letters.add(new ExamLetter("" + i, i < possible ? "possible" : i < possible + impossible ? "impossible" : "fewer", "x",
                    new Party(40, 17, 22, 2000), List.of("music", "supper"), i < hours ? Map.of("music",
                    List.of(new ExamLetter.Wish("end", "<=", null))) : Map.of(), i < orders ? List.of(List.of("music", "supper"))
                    : List.of()));
        }
        return letters;
    }

    @Test
    void twoLettersWithOneIdAreRefused() {
        String two = GOOD.substring(0, GOOD.length() - 1) + "," + GOOD.substring(1);
        assertThatIllegalArgumentException().isThrownBy(() -> read(two)).withMessageContaining("its id is there twice");
    }

    /** The scripts that the author of the letters runs count every plan. Both have to agree, and the kinds are right. */
    @Test
    void javaAndTheAuthorsScriptsAgreeOnWhatCanBeDone() throws IOException {
        JsonNode recorded;
        try (InputStream file = ExamLetterTest.class.getResourceAsStream("/recorded-runs.json")) {
            recorded = JsonMapper.shared().readTree(file).path("letters");
        }
        List<Integer> plans = recorded.valueStream().map(letter -> ((ObjectNode) letter).remove("plans").asInt()).toList();
        List<ExamLetter> letters = ExamLetter.read(new ByteArrayInputStream(recorded.toString()
                .getBytes(StandardCharsets.UTF_8)), WORLD);
        assertThat(letters).hasSizeGreaterThan(25);
        for (int i = 0; i < letters.size(); i++) {
            assertThat(WORLD.canBeDone(letters.get(i))).as(letters.get(i).id())
                    .isEqualTo(plans.get(i) > 0);
        }
        try (InputStream file = ExamLetterTest.class.getResourceAsStream("/filmed-letters.json")) {
            assertThat(ExamLetter.read(file, WORLD)).hasSize(4);
        }
    }
}
