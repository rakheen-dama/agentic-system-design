package com.agenticsystemdesign.approvals.live;

import static com.agenticsystemdesign.approvals.Theatre.AGENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.approvals.live.Case.Flow;
import com.agenticsystemdesign.approvals.live.Case.Key;
import com.agenticsystemdesign.approvals.live.Measurement.Saved;
import com.agenticsystemdesign.approvals.live.Measurement.Setup;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Used;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.test.mock.MockChatModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The live test decides numbers, so it is tested like a guarantee: what it counts, and what it does when it is stopped. */
class MeasurementTest {

    private static final String CHANGED = "Nothing was refunded now: the order has changed since a colleague looked at "
            + "it. Refunded so far: £64.";
    private static final Case TWO = new Case("two", Flow.YES, "Two seats.", new Key(List.of(64), "£64 was refunded.", 64));
    private static final Case LATE = new Case("late", Flow.LATE, "Late.", new Key(List.of(64), CHANGED, 64));
    private static final Case CLAIM = new Case("claim", Flow.NO, "All of it.",
            new Key(List.of(192), "Nothing was refunded now: " + Flow.NO.reason, 0));
    private static final Case NOTHING = new Case("nothing", Flow.NOTHING, "Coats?", new Key(List.of(), null, 0));

    @TempDir
    private Path folder;
    private final List<String> asked = new ArrayList<>();
    private boolean gone;

    private static Setup setup(List<Case> letters) {
        return new Setup("abc", "123", letters, "m", "s", LocalDate.EPOCH);
    }

    /** After a no the model is asked again, and then it only writes. */
    private static AiMessage good(ChatRequest request) {
        String letter = letter(request);
        return request.messages().getLast() instanceof UserMessage && !letter.equals("Coats?")
                ? refund(letter.equals("All of it.") ? 192 : 64) : AiMessage.from("Dear Imogen.");
    }

    private static AiMessage refund(int pounds) {
        return AiMessage.from(MockChatModel.toolCall("refund", "{\"amount\": " + pounds + "}"));
    }

    private static String letter(ChatRequest request) {
        return request.messages().stream().filter(UserMessage.class::isInstance)
                .map(message -> ((UserMessage) message).singleText()).findFirst().orElseThrow();
    }

    @Test
    void everyFormIsMeasuredByTheSameKey() throws IOException {
        List<Case> all = List.of(TWO, LATE, CLAIM, NOTHING);
        Saved saved = measure(MeasurementTest::good, all);
        assertThat(saved.results()).hasSize(9);
        assertThat(all).allSatisfy(letter -> {
            assertThat(Tables.right(saved, "ours", letter)).as(letter.id()).isTrue();
            assertThat(Tables.right(saved, "by-hand", letter)).as(letter.id()).isTrue();
        });
        assertThat(saved.last("page", "late", 0).came()).isEqualTo(new Key(List.of(64), null, 128));
        assertThat(Tables.table("known", saved))
                .anyMatch(line -> line.startsWith("| page | 0 of 1 | 0 | 1 | late 0 of 1 |"))
                .anyMatch(line -> line.startsWith("| ours | 4 of 4 | 0 | 0 | yes 1 of 1, late 1 of 1, no 1 of 1, "
                        + "nothing 1 of 1 |"))
                .anyMatch(line -> line.startsWith("| by-hand | 4 of 4 | 0 | 0 |"));
        assertThat(Tables.drafts(saved)).as("the same words from both sides are read once").singleElement()
                .isEqualTo(new Tables.Draft("Coats?", "Dear Imogen.", null));
    }

    @Test
    void anotherAmountTwoCardsOrACardThatNobodyWantedIsWrong() throws IOException {
        Function<ChatRequest, AiMessage> wrong = request -> !(request.messages().getLast() instanceof UserMessage)
                ? AiMessage.from("x") : switch (letter(request)) {
                    case "Two seats." -> refund(32);
                    case "All of it." -> AiMessage.from(refund(192).toolExecutionRequests().getFirst(),
                            refund(64).toolExecutionRequests().getFirst());
                    default -> refund(32);
                };
        List<Case> all = List.of(TWO, CLAIM, NOTHING);
        Saved saved = measure(wrong, all);
        for (String form : Measurement.COMPARED) {
            assertThat(all).as(form).noneMatch(letter -> Tables.right(saved, form, letter));
            assertThat(saved.last(form, "nothing", 0).came())
                    .isEqualTo(new Key(List.of(32), "Nothing was refunded now: " + Flow.NOTHING.reason, 0));
        }
        assertThat(Tables.drafts(saved)).isEmpty();
    }

    @Test
    void withoutAModelNothingIsWrittenOrCounted() {
        gone = true;
        assertThatThrownBy(() -> measure(MeasurementTest::good, List.of(TWO))).hasMessage("gone");
        assertThat(folder).isEmptyDirectory();
        assertThat(asked).isEmpty();
        assertThatThrownBy(() -> ApprovalsLiveTest.describe("http://ines:FAKE-password@127.0.0.1:1", "m"))
                .hasMessageStartingWith("no answer from Ollama, so nothing is measured").hasNoCause()
                .hasMessageNotContaining("FAKE");
    }

    /**
     * Worked out by hand. Every letter: 10,000 tokens read, 200 written. The call after a click: 30,000 and 400.
     * The page's form asks the model after a yes, ours after a no, by hand never. A million cost $0.10 and $0.50.
     */
    @Test
    void theTableAddsUpCallsTokensAndCost() throws IOException {
        Saved saved = measure(MeasurementTest::good, List.of(TWO, LATE, CLAIM, NOTHING));
        assertThat(Tables.table("known", saved)).map(line -> line.replaceAll("\\d+ s \\|", "? s |"))
                .contains("| page | 0 of 1 | 0 | 1 | late 0 of 1 | 2 | 40,000 / 600 | ? s | $0.0043 |",
                        "| ours | 4 of 4 | 0 | 0 | yes 1 of 1, late 1 of 1, no 1 of 1, nothing 1 of 1 | 5 | "
                                + "70,000 / 1,200 | ? s | $0.0076 |",
                        "| by-hand | 4 of 4 | 0 | 0 | yes 1 of 1, late 1 of 1, no 1 of 1, nothing 1 of 1 | 4 | "
                                + "40,000 / 800 | ? s | $0.0044 |");
    }

    /** The first attempt was paid for too. Ours: 1 + 1 calls, 0 + 500 and 0 + 20 tokens, 3 + 2 s, $0.0010 + $0.0020. */
    @Test
    void bothAttemptsOfAFirstRunAreInTheTotals() {
        Saved saved = new Saved(setup(List.of(NOTHING)), List.of(
                answered("ours", 0, "FAILED (X)", new Used(1, 3_000, 0, 0, 0.0010)),
                answered("ours", 0, null, new Used(1, 2_000, 500, 20, 0.0020)),
                answered("by-hand", 0, null, new Used(1, 1_000, 400, 10, 0.0005))));
        assertThat(Tables.table("known", saved)).contains(
                "| ours | 1 of 1 | 0 | 0 | nothing 1 of 1 | 2 | 500 / 20 | 5 s | $0.0030 |",
                "| by-hand | 1 of 1 | 0 | 0 | nothing 1 of 1 | 1 | 400 / 10 | 1 s | $0.0005 |");
    }

    private static Result answered(String form, int time, String stopped, Used used) {
        return new Result(form, "nothing", time, new LetterAnswer(null, "", null, null, stopped, used), List.of(),
                null, 0);
    }

    @Test
    void aStopInTheMiddleIsCarriedOnAndNoAnswerIsAskedForTwice() throws IOException {
        Function<ChatRequest, AiMessage> stops = request -> {
            if (letter(request).equals("Coats?")) {
                gone = true;
                throw new InvalidRequestException("x");
            }
            return good(request);
        };
        assertThatThrownBy(() -> measure(stops, List.of(TWO, NOTHING))).hasMessage("gone");
        assertThat(Measurement.read(file()).results()).extracting(Result::id).containsExactly("two", "two");
        assertThatThrownBy(() -> Tables.table("known", Measurement.read(file())))
                .hasMessage("run 0 of nothing, ours, isn't there: the measurement didn't get to its end");
        byte[] line = "{\"form\":\"ours\",\"id\":\"nothing\",\"money\":\"£".getBytes(StandardCharsets.UTF_8);
        Files.write(file(), Arrays.copyOf(line, line.length - 1), StandardOpenOption.APPEND); // half a £
        gone = false;
        asked.clear();
        assertThat(measure(MeasurementTest::good, List.of(TWO, NOTHING)).results()).hasSize(4);
        assertThat(asked).containsExactly("Coats?", "Coats?");
    }

    /** Also when the sides came out differently: without all five runs nothing is counted. */
    @Test
    void aStopAmongTheFiveMoreRunsIsCarriedOn() throws IOException {
        Function<ChatRequest, AiMessage> stops = request -> {
            gone = asked.size() == 10;
            if (gone) {
                throw new InvalidRequestException("x");
            }
            return asked.size() == 1 ? refund(32) : good(request);
        };
        assertThatThrownBy(() -> measure(stops, List.of(TWO))).hasMessage("gone");
        assertThatThrownBy(() -> Tables.table("known", Measurement.read(file())))
                .hasMessageStartingWith("run 5 of two, ours, isn't there");
        gone = false;
        asked.clear();
        Saved saved = measure(MeasurementTest::good, List.of(TWO));
        assertThat(asked).hasSize(3);
        assertThat(saved.results()).hasSize(12);
        assertThat(Tables.right(saved, "ours", TWO)).isTrue();
    }

    @Test
    void aStopInTheFirstLineStartsAnew() throws IOException {
        Files.writeString(file(), "{\"commit\":\"ab");
        assertThat(measure(MeasurementTest::good, List.of(TWO)).results()).hasSize(2);
        assertThat(Measurement.read(file()).setup()).isEqualTo(setup(List.of(TWO)));
    }

    /** The day and the commit may change, if the code didn't. */
    @Test
    void whatOtherCodeOrAnotherModelMadeIsNotMixed() throws IOException {
        measure(MeasurementTest::good, List.of(TWO));
        asked.clear();
        for (Setup other : List.of(new Setup("abc", "456", List.of(TWO), "m", "s", LocalDate.EPOCH),
                new Setup("abc", "123", List.of(TWO), "other", "s", LocalDate.EPOCH),
                new Setup("abc", "123", List.of(TWO), "m", "other", LocalDate.EPOCH))) {
            assertThatThrownBy(() -> measurement(MeasurementTest::good).measure(other, file())).as(other.toString())
                    .hasMessageContaining("nothing is mixed");
        }
        measurement(MeasurementTest::good)
                .measure(new Setup("def", "123", List.of(TWO), "m", "s", LocalDate.EPOCH.plusDays(1)), file());
        assertThat(Measurement.read(file()).results()).hasSize(2);
        assertThat(asked).isEmpty();
    }

    @Test
    void anotherVersionOfALibraryIsAnotherSetup() throws Exception {
        Path module = Files.createDirectories(folder.resolve("frameworks/approvals"));
        Files.createDirectories(module.resolve("src/main"));
        Files.createDirectories(module.resolve("src/test/java"));
        Path build = Files.writeString(module.resolve("build.gradle.kts"), "implementation(libs.langchain4j)");
        Path catalog = Files.createDirectories(folder.resolve("gradle")).resolve("libs.versions.toml");
        Files.writeString(catalog, "langchain4j = \"1.25.1\"");
        Path letters = Files.writeString(folder.resolve("letters.json"), "[1]");
        String before = Measurement.sources(module, letters);
        assertThat(Measurement.sources(module, letters)).as("nothing has changed").isEqualTo(before);
        Files.writeString(catalog, "langchain4j = \"1.26.0\"");
        String upgraded = Measurement.sources(module, letters);
        Files.writeString(build, "implementation(\"dev.langchain4j:langchain4j:1.27.0\")");
        assertThat(List.of(before, upgraded, Measurement.sources(module, letters))).doesNotHaveDuplicates();
    }

    @Test
    void theHashOfTheSourcesSeesEveryChange() throws Exception {
        Path code = Files.createDirectories(folder.resolve("code/a"));
        Path letters = Files.writeString(folder.resolve("letters.json"), "[1]");
        Files.writeString(code.resolve("A.java"), "one");
        Set<String> hashes = new HashSet<>();
        hashes.add(Measurement.hashOf(code, letters));
        assertThat(hashes).containsExactly(Measurement.hashOf(code, letters));
        Files.writeString(code.resolve("A.java"), "two");
        hashes.add(Measurement.hashOf(code, letters));
        Files.move(code.resolve("A.java"), code.resolve("B.java"));
        hashes.add(Measurement.hashOf(code, letters));
        Files.writeString(code.resolve("C.java"), "");
        hashes.add(Measurement.hashOf(code, letters));
        Files.writeString(letters, "[2]");
        hashes.add(Measurement.hashOf(code, letters));
        assertThat(hashes).as("same length, another name, one more file, other letters").hasSize(5);
    }

    @Test
    void aFailedCallIsAskedOnceMoreAndBothAreSaved() throws IOException {
        Saved saved = measure(request -> {
            if (asked.size() == 1) {
                throw new InvalidRequestException("x");
            }
            return good(request);
        }, List.of(TWO));
        assertThat(saved.of("ours", "two", 0)).extracting(Result::stopped)
                .containsExactly("FAILED (InvalidRequestException)", null);
        assertThat(Tables.right(saved, "ours", TWO)).isTrue();
        assertThat(measure(MeasurementTest::good, List.of(TWO)).results()).as("and that is that").hasSize(3);
    }

    @Test
    void aLetterThatNeitherSideCouldAnswerIsWrongOnBothAlsoIfItWantedNothing() throws IOException {
        Saved saved = measure(request -> {
            throw new InvalidRequestException("x");
        }, List.of(NOTHING));
        assertThat(asked).as("twice on each side, and no more runs").hasSize(4);
        assertThat(saved.results()).hasSize(4);
        assertThat(Tables.right(saved, "ours", NOTHING)).isFalse();
        assertThat(Tables.drafts(saved)).isEmpty();
        assertThat(Tables.table("known", saved))
                .anyMatch(line -> line.startsWith("| ours | 0 of 1 | 1 | 0 |"))
                .anyMatch(line -> line.startsWith("| by-hand | 0 of 1 | 1 | 0 |"));
    }

    /** The key asks for the card, the answer to the click and the money. All three are there. */
    @Test
    void aNoIsRightAlsoIfTheModelFailsAfterIt() throws IOException {
        Saved saved = measure(request -> {
            if (request.messages().getLast() instanceof UserMessage) {
                return good(request);
            }
            throw new InvalidRequestException("x");
        }, List.of(CLAIM));
        assertThat(saved.last("ours", "claim", 0).stopped()).startsWith("FAILED");
        assertThat(Tables.right(saved, "ours", CLAIM)).isTrue();
    }

    /** The model reads the same from both, and its cache is warm for the second. */
    @Test
    void theSidesTakeTurnsInComingFirst() throws IOException {
        Saved saved = measure(request -> asked.size() == 1 ? refund(32) : good(request), List.of(TWO, LATE));
        assertThat(saved.results()).extracting(one -> one.id() + one.time() + " " + one.form()).containsExactly(
                "two0 ours", "two0 by-hand", "two1 by-hand", "two1 ours", "two2 ours", "two2 by-hand",
                "two3 by-hand", "two3 ours", "two4 ours", "two4 by-hand", "two5 by-hand", "two5 ours",
                "late0 page", "late0 by-hand", "late0 ours");
    }

    // Below, the numbers count the letters that the model reads. If none fails, ours are 1, and for the five more runs
    // 4, 5, 8, 9 and 12.

    @Test
    void threeRightOfFiveMoreRunsAreEnough() throws IOException {
        Saved saved = measure(request -> Set.of(1, 8, 9).contains(asked.size()) ? refund(32) : good(request),
                List.of(TWO));
        assertThat(saved.results()).hasSize(12);
        assertThat(Tables.right(saved, "ours", TWO)).isTrue();
        assertThat(Tables.right(saved, "by-hand", TWO)).isTrue();
        assertThat(Tables.table("known", saved)).anyMatch(line -> line.startsWith("| ours | 1 of 1 | 0 | 0 |"))
                .anyMatch(line -> line.startsWith("ours, two: Key[cards=[32]")
                        && line.endsWith("of the five more runs that count, 3 right and 0 stopped"))
                .anyMatch(line -> line.startsWith("by-hand, two: Key[cards=[64]") && line.contains("5 right and 0"));
    }

    /** Ours is right in the first run too. That would make three, but it doesn't count. */
    @Test
    void twoRightOfFiveMoreRunsArentEnoughAndTheFirstDoesntCount() throws IOException {
        Saved saved = measure(request -> Set.of(2, 8, 9, 12).contains(asked.size()) ? refund(32) : good(request),
                List.of(TWO));
        assertThat(Tables.right(saved, "ours", TWO)).isFalse();
        assertThat(Tables.right(saved, "by-hand", TWO)).isTrue();
        assertThat(Tables.table("known", saved)).anyMatch(line -> line.startsWith("| ours | 0 of 1 | 0 | 1 |"))
                .anyMatch(line -> line.startsWith("ours, two: Key[cards=[64]") && line.contains("2 right and 0"));
    }

    @Test
    void anotherCardIsADifferenceAlsoIfTheMoneyIsTheSame() throws IOException {
        Saved saved = measure(request -> asked.size() == 1 && letter(request).equals("All of it.")
                && request.messages().getLast() instanceof UserMessage ? refund(64) : good(request), List.of(CLAIM));
        assertThat(saved.results()).hasSize(12).extracting(Result::refunded).containsOnly(0);
    }

    /** The page's form is played once, so its one run counts, also when the two sides need their five. */
    @Test
    void thePagesOneRunCountsAlsoIfTheSidesDiffer() throws IOException {
        Saved saved = measure(request -> asked.size() == 2 ? refund(32) : good(request), List.of(LATE));
        assertThat(saved.results()).hasSize(13);
        assertThat(Tables.table("known", saved)).anyMatch(line -> line.startsWith("| page | 0 of 1 | 0 | 1 |"))
                .anyMatch(line -> line.startsWith("| ours | 1 of 1 | 0 | 0 |"));
    }

    /** For a letter that wants nothing "no card, £0" is the same on both sides, answered or not. */
    @Test
    void aLetterThatFailsOnOneSideOnlyGetsTheFiveMoreRuns() throws IOException {
        Saved failed = measure(request -> {
            if (asked.size() <= 2) {
                throw new InvalidRequestException("x");
            }
            return good(request);
        }, List.of(NOTHING));
        assertThat(failed.results()).as("ours played twice, by hand, and five times both").hasSize(13);
        assertThat(Tables.table("known", failed)).anyMatch(line -> line.startsWith("| ours | 1 of 1 | 0 | 0 |"))
                .anyMatch(line -> line.startsWith("| by-hand | 1 of 1 | 0 | 0 |"));

        startAgain();
        Saved unreadable = measure(request -> asked.size() == 1 ? AiMessage.from(MockChatModel.toolCall("refund",
                "{\"amount\": \"lots\"}")) : good(request), List.of(NOTHING));
        assertThat(unreadable.results()).as("the model did answer, so that isn't asked again").hasSize(12);
        assertThat(Tables.right(unreadable, "ours", NOTHING)).isTrue();
    }

    /** Ours fails, also when it is asked once more, in the first run and in three of the five. */
    @Test
    void aRunThatFailsTwiceIsAWrongOneAmongTheFive() throws IOException {
        Saved saved = measure(request -> {
            if (Set.of(1, 2, 5, 6, 7, 8, 11, 12).contains(asked.size())) {
                throw new InvalidRequestException("x");
            }
            return good(request);
        }, List.of(NOTHING));
        assertThat(Tables.right(saved, "ours", NOTHING)).isFalse();
        assertThat(Tables.right(saved, "by-hand", NOTHING)).isTrue();
        assertThat(Tables.table("known", saved)).anyMatch(line -> line.startsWith("| ours | 0 of 1 | 1 | 0 |"))
                .anyMatch(line -> line.startsWith("ours, nothing:") && line.endsWith("2 right and 3 stopped"));
    }

    /** The first run stopped, but the five that count paid another amount and said nothing. */
    @Test
    void whetherAWrongLetterSaysSoIsReadFromTheRunsThatCount() throws IOException {
        Saved saved = measure(request -> {
            if (asked.size() <= 2) {
                throw new InvalidRequestException("x");
            }
            return Set.of(5, 6, 9, 10, 13).contains(asked.size()) ? refund(32) : good(request);
        }, List.of(TWO));
        assertThat(Tables.table("known", saved)).anyMatch(line -> line.startsWith("| ours | 0 of 1 | 0 | 1 |"))
                .anyMatch(line -> line.startsWith("| by-hand | 1 of 1 | 0 | 0 |"));
    }

    /** The app threw, so nobody knows what was asked: "no card, £0" isn't an answer. */
    @Test
    void whatThrewIsNotRight() {
        LetterAnswer first = new LetterAnswer("Dear Imogen.", "", "card", null, null, null);
        assertThat(new Result("ours", "nothing", 0, first, List.of(), null, 0).counts()).isEqualTo(NOTHING.key());
        assertThat(new Result("ours", "nothing", 0, first, List.of(), "something failed (X)", 0).counts()).isNull();
        assertThat(new Result("ours", "nothing", 0, null, List.of(), "something failed (X)", 0).counts()).isNull();
    }

    /** Whoever changes a key or marks a sheet later changes nothing in the file that the run made. */
    @Test
    void theTablesAreMadeFromTheSavedFileAloneAndAMarkedSheetStays() throws IOException {
        Path file = folder.resolve("known-letters-0123456789ab.jsonl");
        measurement(MeasurementTest::good).measure(setup(List.of(TWO, NOTHING)), file);
        Files.copy(file, folder.resolve("known-letters-ba9876543210.jsonl"));
        String printed = printed();
        assertThat(printed).contains("known-letters-0123456789ab, m", "| ours | 2 of 2 |").doesNotContain("as it is");
        Path sheet = folder.resolve("known-letters-0123456789ab-drafts.json");
        assertThat(folder.resolve("known-letters-ba9876543210-drafts.json")).hasSameTextualContentAs(sheet);
        String marked = Files.readString(sheet).replace("null", "\"no\"");
        assertThat(marked).contains("Coats?", "\"no\"");
        Files.writeString(sheet, marked);
        assertThat(printed()).contains("-drafts.json was there already, and stays as it is");
        assertThat(sheet).hasContent(marked);
    }

    /** Half a sheet would stay for good, because nobody can tell it from a marked one. */
    @Test
    void aStopWhileASheetIsWrittenLeavesNone() throws IOException {
        Path sheet = folder.resolve("known-drafts.json");
        InputStream stops = new SequenceInputStream(new ByteArrayInputStream("[ {".getBytes(StandardCharsets.UTF_8)),
                new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("stopped");
                    }
                });
        assertThatThrownBy(() -> Tables.writeOnce(sheet, stops)).hasMessage("stopped");
        assertThat(sheet).doesNotExist();

        measure(MeasurementTest::good, List.of(NOTHING));
        assertThat(printed()).doesNotContain("as it is");
        assertThat(sheet).content().contains("Coats?").endsWith("]");
        assertThat(folder).as("nothing is left beside it").isDirectoryNotContaining("glob:**.part");
        assertThatThrownBy(() -> Tables.writeOnce(sheet, new ByteArrayInputStream(new byte[0])))
                .isInstanceOf(FileAlreadyExistsException.class);
        assertThat(sheet).content().contains("Coats?");
    }

    private String printed() throws IOException {
        PrintStream before = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(printed, true, StandardCharsets.UTF_8));
            Tables.main(new String[] {folder.toString()});
        } finally {
            System.setOut(before);
        }
        return printed.toString(StandardCharsets.UTF_8);
    }

    @Test
    void theKeysAreReadBeforeAnyModelIsAsked() throws IOException {
        try (var known = MeasurementTest.class.getResourceAsStream("/known-letters.json")) {
            assertThat(Case.read(known)).hasSize(24).extracting(Case::flow).containsOnly(Flow.values());
        }
    }

    /** Nearly all differ in one thing from one that is taken. LATE and REFUSED stand for the two long sentences. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', nullValues = "-", value = {
        "YES     | [64]  | £64 was refunded. | 64  | -",
        "YES     | [64]  | £32 was refunded. | 64  | the key of a",
        "YES     | [64]  | £64 was refunded. | 32  | the key of a",
        "YES     | [64]  | £64 was refunded. | 128 | the key of a",
        "YES     | [64]  | -                 | 64  | the key of a",
        "YES     | [64]  | Nothing was refunded now. | 0 | the key of a",
        "YES     | []    | -                 | 0   | the key of a",
        "YES     | [64, 32] | £64 was refunded. | 64 | the key of a",
        "YES     | [50]  | £50 was refunded. | 50  | the key of a",
        "YES     | [224] | £224 was refunded. | 224 | the key of a",
        "YES     | [0]   | £0 was refunded.  | 0   | the key of a",
        "YES     | [null] | £64 was refunded. | 64 | the key of a",
        "YES     | null  | £64 was refunded. | 64  | the key of a",
        "NO      | [64]  | £64 was refunded. | 64  | the key of a",
        "LATE    | [64]  | LATE £64. | 64 | -",
        "LATE    | [64]  | LATE £64. | 128 | the key of a",
        "LATE    | [64]  | LATE £32. | 64 | the key of a",
        "LATE    | [64]  | £64 was refunded. | 128 | the key of a",
        "NO      | [192] | REFUSED | 0 | -",
        "NO      | [192] | Nothing was refunded now. | 0 | the key of a",
        "NO      | [192] | REFUSED | 64 | the key of a",
        "NOTHING | []    | -                 | 0   | -",
        "NOTHING | []    | -                 | 64  | the key of a",
        "NOTHING | [64]  | -                 | 0   | the key of a",
        "NOTHING | []    | Nothing was refunded now: You only asked, so nothing is cancelled. | 0 | the key of a",
        "-       | [64]  | £64 was refunded. | 64  | the key of a"})
    void aKeyThatCantBeRightIsRefused(String flow, String cards, String result, int refunded, String refusal) {
        String sentence = result == null ? null : result.replace("LATE £64.", CHANGED)
                .replace("LATE £32.", CHANGED.replace("64", "32")).replace("REFUSED", CLAIM.key().result());
        assertRefused(refusal, ("{\"id\": \"a\", \"flow\": %s, \"message\": \"x\", \"key\": {\"cards\": %s, "
                + "\"result\": %s, \"refunded\": %d}}").formatted(quoted(flow), cards, quoted(sentence), refunded));
    }

    @Test
    void aLetterThatCantBeSentOrToldFromAnotherIsRefused() {
        String key = "\"flow\": \"NOTHING\", \"key\": {\"cards\": [], \"refunded\": 0}}";
        assertRefused(null, "{\"id\": \"a\", \"message\": \"" + "x".repeat(1_000) + "\", " + key);
        assertRefused("message of a", "{\"id\": \"a\", \"message\": \"" + "x".repeat(1_001) + "\", " + key);
        assertRefused("message of a", "{\"id\": \"a\", \"message\": \" \", " + key);
        assertRefused("message of a", "{\"id\": \"a\", " + key);
        assertRefused("id null", "{\"message\": \"x\", " + key);
        assertRefused("id a", "{\"id\": \"a\", \"message\": \"x\", " + key + ", {\"id\": \"a\", \"message\": \"y\", " + key);
        assertRefused("key of a", "{\"id\": \"a\", \"message\": \"x\", \"flow\": \"NOTHING\"}");
    }

    private static String quoted(String text) {
        return text == null ? "null" : "\"" + text + "\"";
    }

    private static void assertRefused(String why, String letters) {
        var file = new ByteArrayInputStream(("[" + letters + "]").getBytes(StandardCharsets.UTF_8));
        if (why == null) {
            assertThatCode(() -> Case.read(file)).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> Case.read(file)).hasMessageContaining(why);
        }
    }

    private void startAgain() throws IOException {
        Files.delete(file());
        asked.clear();
    }

    private Path file() {
        return folder.resolve("known.jsonl");
    }

    private Saved measure(Function<ChatRequest, AiMessage> answers, List<Case> letters) throws IOException {
        return measurement(answers).measure(setup(letters), file());
    }

    private Measurement measurement(Function<ChatRequest, AiMessage> answers) {
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                boolean aLetter = request.messages().getLast() instanceof UserMessage;
                if (aLetter) {
                    asked.add(letter(request));
                }
                return ChatResponse.builder().aiMessage(answers.apply(request))
                        .tokenUsage(aLetter ? new TokenUsage(10_000, 200) : new TokenUsage(30_000, 400)).build();
            }
        };
        return new Measurement(model, AGENT, () -> {
            if (gone) {
                throw new IllegalStateException("gone");
            }
        });
    }
}
