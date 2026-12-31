package com.agenticsystemdesign.approvals.live;

import static com.agenticsystemdesign.approvals.Theatre.AGENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.approvals.live.Case.Flow;
import com.agenticsystemdesign.approvals.live.Case.Key;
import com.agenticsystemdesign.approvals.live.Measurement.Saved;
import com.agenticsystemdesign.approvals.live.Measurement.Setup;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.test.mock.MockChatModel;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The live test decides numbers, so it is tested like a guarantee: what it counts, and what it does when it is stopped. */
class MeasurementTest {

    private static final String CHANGED = "Nothing was refunded now: the order has changed since a colleague looked at "
            + "it. Refunded so far: £64.";
    private static final Case TWO = new Case("two", Flow.YES, "Two seats.", new Key(List.of(64), "£64 was refunded.", 64));
    private static final Case LATE = new Case("late", Flow.LATE, "Late.", new Key(List.of(64), CHANGED, 64));
    private static final Case CLAIM = new Case("claim", Flow.NO, "All of it.",
            new Key(List.of(192), "Nothing was refunded now: " + Flow.NO.reason, 0));
    private static final Case NOTHING = new Case("nothing", Flow.NOTHING, "Coats?", new Key(List.of(), null, 0));
    private static final Setup SETUP = new Setup("abc", "123", "m", "s", LocalDate.EPOCH);

    @TempDir
    private Path folder;
    private final List<String> asked = new ArrayList<>();
    private boolean gone;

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
        assertThat(Tables.table("known", all, saved))
                .anyMatch(line -> line.startsWith("| page | 0 of 1 | 0 | 1 | late 0 of 1 |"))
                .anyMatch(line -> line.startsWith("| ours | 4 of 4 | 0 | 0 | yes 1 of 1, late 1 of 1, no 1 of 1, "
                        + "nothing 1 of 1 | 5 |"))
                .anyMatch(line -> line.startsWith("| by-hand | 4 of 4 | 0 | 0 |"));
        assertThat(Tables.drafts(all, saved)).as("the same words from both sides are read once").singleElement()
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
        assertThat(Tables.drafts(all, saved)).isEmpty();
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
        Files.writeString(file(), "{\"form\":\"ours\",\"id\":\"noth", StandardOpenOption.APPEND);
        gone = false;
        asked.clear();
        assertThat(measure(MeasurementTest::good, List.of(TWO, NOTHING)).results()).hasSize(4);
        assertThat(asked).containsExactly("Coats?", "Coats?");

        Setup other = new Setup("abc", "456", "m", "s", LocalDate.EPOCH);
        assertThatThrownBy(() -> measurement(MeasurementTest::good).measure(List.of(TWO), other, file()))
                .hasMessageContaining("nothing is mixed");
        assertThat(Measurement.read(file()).results()).hasSize(4);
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
    void aLetterThatNobodyCouldAnswerIsWrongAlsoIfItWantedNothing() throws IOException {
        Saved saved = measure(request -> {
            throw new InvalidRequestException("x");
        }, List.of(NOTHING));
        assertThat(Tables.right(saved, "ours", NOTHING)).isFalse();
        assertThat(Tables.table("known", List.of(NOTHING), saved))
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

    /** Both read the same request, so a difference is chance. The first answer is wrong here, and by hand comes second. */
    @Test
    void ifTheSidesDifferTheMajorityOfFiveMoreRunsCounts() throws IOException {
        Saved saved = measure(request -> asked.size() == 1 ? refund(32) : good(request), List.of(TWO));
        assertThat(saved.results()).hasSize(12);
        assertThat(Tables.right(saved, "ours", TWO)).isTrue();
        assertThat(Tables.table("known", List.of(TWO), saved))
                .anyMatch(line -> line.startsWith("ours, two: Key[cards=[32]") && line.contains("in most of five"));
        Files.delete(file());
        asked.clear();
        Saved mostlyWrong = measure(request -> asked.size() % 2 == 1 && asked.size() != 5 ? refund(32) : good(request),
                List.of(TWO));
        assertThat(Tables.right(mostlyWrong, "ours", TWO)).isFalse();
        assertThat(Tables.right(mostlyWrong, "by-hand", TWO)).isTrue();
    }

    @Test
    void theKeysAreReadBeforeAnyModelIsAsked() throws IOException {
        try (var known = MeasurementTest.class.getResourceAsStream("/known-letters.json")) {
            assertThat(Case.read(known)).hasSize(24).extracting(Case::flow).containsOnly(Flow.values());
        }
        String key = "[{\"id\": \"a\", \"flow\": \"YES\", \"message\": \"x\", \"key\": {\"cards\": [], \"refunded\": 0}}]";
        assertThatThrownBy(() -> Case.read(new ByteArrayInputStream(key.getBytes()))).hasMessageContaining("key of a");
    }

    private Path file() {
        return folder.resolve("known.jsonl");
    }

    private Saved measure(Function<ChatRequest, AiMessage> answers, List<Case> letters) throws IOException {
        return measurement(answers).measure(letters, SETUP, file());
    }

    private Measurement measurement(Function<ChatRequest, AiMessage> answers) {
        ChatModel model = MockChatModel.thatResponds(request -> {
            if (request.messages().getLast() instanceof UserMessage) {
                asked.add(letter(request));
            }
            return answers.apply(request);
        }).thenRepeats();
        return new Measurement(model, AGENT, () -> {
            if (gone) {
                throw new IllegalStateException("gone");
            }
        });
    }
}
