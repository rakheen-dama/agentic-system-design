package com.agenticsystemdesign.multiagentcoordination.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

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
        assertThat(letter.namesAnOrderOrAnHour()).isTrue();
        assertThat(letter.namesAnHour()).isTrue();
        assertThat(read(GOOD.replace(", \"supper\": [[\"start\", \">=\", 18]]", "").replace("[\"supper\", \"music\"]", ""))
                .getFirst().namesAnOrderOrAnHour()).isFalse();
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
            "request": "A party!",         |                                     | can't be read
            "order": [["supper", "music"]] | "ordre": []                         | can't be read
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
            """)
    void oneMistakeRefusesTheWholeFile(String right, String wrong, String says) {
        assertThat(GOOD).contains(right);
        assertThatIllegalArgumentException().isThrownBy(() -> read(GOOD.replace(right, wrong == null ? "" : wrong)))
                .withMessageStartingWith("letter '").withMessageContaining(says);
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
        List<ExamLetter> letters = ExamLetter.read(new ByteArrayInputStream(recorded.toString()
                .getBytes(StandardCharsets.UTF_8)), WORLD);
        assertThat(letters).hasSizeGreaterThan(25);
        for (int i = 0; i < letters.size(); i++) {
            assertThat(WORLD.canBeDone(letters.get(i))).as(letters.get(i).id())
                    .isEqualTo(((ArrayNode) recorded).get(i).path("plans").asInt() > 0);
        }
        try (InputStream file = ExamLetterTest.class.getResourceAsStream("/filmed-letters.json")) {
            assertThat(ExamLetter.read(file, WORLD)).hasSize(4);
        }
    }
}
