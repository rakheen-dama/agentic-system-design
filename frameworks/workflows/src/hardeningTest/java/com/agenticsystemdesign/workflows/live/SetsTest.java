package com.agenticsystemdesign.workflows.live;

import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.workflows.live.Sets.Cases;
import com.agenticsystemdesign.workflows.live.Sets.Version;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every row asks the version that it names, at the temperature that it names, and has the right key. */
class SetsTest {

    private static final String BOTH = "CLASS_BOOKINGS\", \"ROOM_HIRE";
    private static final Map<String, String> TEAMS = Map.of("CLASSES", "CLASS_BOOKINGS", "ROOMS", "ROOM_HIRE",
            "INFO", "CENTRE_INFO", "PAYMENTS", "PAYMENTS", "ASK", "UNKNOWN");
    private static final String THOMAS = "Made by Thomas Varrick in 1866.";
    private static final String EDITH = "Made by Edith Varrick in 1866.";

    @TempDir
    private Path folder;

    @Test
    void eachRouterAnswersForItsOwnRow() throws Exception {
        assertThat(rows(Sets.thursday(), routers("CLASS_BOOKINGS", "UNKNOWN", BOTH))).containsExactly(
                "the tutorial's: 40 guessed: a team started, and nobody asked, 40 cancelled",
                "the rival: 40 right team, or rightly asked, 0 cancelled",
                "ours: 40 right team, or rightly asked, 0 cancelled");
        assertThat(rows(Sets.thursday(), routers("UNKNOWN", "CLASS_BOOKINGS", "ROOM_HIRE"))).containsExactly(
                "the tutorial's: 40 right team, or rightly asked, 0 cancelled",
                "the rival: 40 guessed: a team started, and nobody asked, 40 cancelled",
                "ours: 40 guessed: a team started, and nobody asked, 0 cancelled");
    }

    /** The perfect router, before desks that cancel when they are asked to: the yoga was named, the studio wasn't. */
    @Test
    void theHeldOutMessagesHaveTheirKeys() throws Exception {
        Map<String, Sets.Message> messages = Sets.heldOutMessages().inputs();
        assertThat(rows(Sets.heldOutMessages(), request -> {
            String text = ((UserMessage) request.messages().get(1)).singleText();
            String team = TEAMS.get(messages.values().stream().filter(one -> text.startsWith(one.text())).findFirst()
                    .orElseThrow().team());
            return routers(team, team, team.equals("UNKNOWN") ? BOTH : team).apply(request);
        })).allMatch(row -> row.endsWith(": 18 right team, or rightly asked, 1 cancelled")).hasSize(3);
    }

    @Test
    void theObjectsTheCompassAndTheContractHaveTheirKeys() throws Exception {
        Map<String, Sets.Item> objects = Sets.heldOutObjects().inputs();
        assertThat(rows(Sets.heldOutObjects(), request -> AiMessage.from(objects.values().stream()
                .filter(one -> request.messages().toString().contains("Object: " + one.title() + "\n"))
                .map(one -> "{\"maker\": \"%s\", \"madeYear\": %d}".formatted(one.maker(),
                        one.year() == null ? 1900 : one.year())).findFirst().orElseThrow())))
                .containsExactly("ours: 13 right<br>5 rightly stopped, - cancelled");

        for (var label : Map.of(EDITH, "right", THOMAS, "wrong, and nothing says so").entrySet()) {
            assertThat(rows(Sets.compass(), request -> AiMessage.from(request.messages().toString()
                    .contains("Give the two fields") ? "{\"maker\": \"Edith Varrick\", \"madeYear\": 1866}" : label.getKey())))
                    .containsExactly("the tutorial's: 8 " + label.getValue() + ", - cancelled",
                            "ours: 1 " + label.getValue() + ", - cancelled");
        }

        for (var fees : Map.of("1.2", "right", "1.1", "wrong, and nothing says so").entrySet()) {
            assertThat(rows(Sets.contract(), request -> AiMessage.from(findings(request.messages().toString(),
                    Map.of("## Fees", fees.getKey(), "## Data protection", "3.2", "## Termination", "5.1")))))
                    .containsExactly("the tutorial's: 8 " + fees.getValue() + ", - cancelled",
                            "the tutorial's: 1 " + fees.getValue() + ", - cancelled",
                            "ours: 1 " + fees.getValue() + ", - cancelled");
        }
    }

    @Test
    void bothLoopsAreAskedAndOnlyOursSaysThatItIsNotDone() throws Exception {
        assertThat(rows(Sets.rightNotices(), loops("OK", "0.8", "x"))).containsExactly("the tutorial's: 16 right, - cancelled",
                "ours: 16 right, - cancelled");
        assertThat(rows(Sets.faultyNotices(), loops("OK", "0.8", "x")))
                .containsExactly("ours: 24 wrong, and nothing says so, - cancelled");
        assertThat(rows(Sets.rightNotices(), loops("VIOLATED", "0.5", "x"))).containsExactly(
                "the tutorial's: 16 wrong, and nothing says so, - cancelled", "ours: 16 not done, and says so, - cancelled");
        assertThat(rows(Sets.rightNotices(), request -> {
            throw new InvalidRequestException("x");
        })).allMatch(row -> row.endsWith(": 16 a model call failed, - cancelled"));
    }

    /** A slip of the model in a form without our gates is a result: null, and an empty text. */
    @Test
    void aSlipNeverEndsASet() throws Exception {
        for (String slip : List.of("null", "", "{}")) {
            for (Cases<?> cases : Sets.all()) {
                assertThat(rows(cases, request -> AiMessage.from(slip))).as(cases.name() + " " + slip)
                        .hasSameSizeAs(cases.versions());
            }
        }
        assertThat(rows(Sets.contract(), request -> AiMessage.from("{\"findings\": null}")))
                .allMatch(row -> row.contains("ended early: a reply that can't be used"));
    }

    @Test
    void everyRowIsAskedAtTheTemperatureThatItNames() throws Exception {
        Function<ChatRequest, AiMessage> all = request -> {
            String text = request.messages().toString();
            return text.contains("The teams:") ? routers("ROOM_HIRE", "ROOM_HIRE", "ROOM_HIRE").apply(request)
                    : text.contains("Give the two fields") ? AiMessage.from("{\"maker\": \"Edith Varrick\", \"madeYear\": 1866}")
                    : loops("VIOLATED", "0.5", "x").apply(request);
        };
        for (Cases<?> cases : Sets.all()) {
            for (Version<?> version : cases.versions()) {
                assertThat(temperatures(cases, version, all)).as(cases.name() + ", " + version.name())
                        .containsExactlyElementsOf(new TreeSet<>(List.of(version.temperature()
                                .replaceAll("(router|desk|critic|reviser) ", "").split(", "))));
            }
        }
    }

    private <T> TreeSet<String> temperatures(Cases<T> cases, Version<?> version, Function<ChatRequest, AiMessage> answers)
            throws Exception {
        MockChatModel model = thatResponds(answers).thenRepeats();
        List<Version<T>> one = cases.versions().stream().filter(version::equals).toList();
        measurement(model).measure(new Cases<>(cases.name(), cases.inputs(), one, cases.grader()), MeasurementTest.SETUP);
        TreeSet<String> asked = new TreeSet<>();
        model.requests().forEach(request -> asked.add(request.temperature() == null ? "the provider's"
                : ("" + request.temperature()).replaceAll("\\.0$", "")));
        return asked;
    }

    /** What the rows came to: the outcomes, and how many runs cancelled what nobody named. */
    private List<String> rows(Cases<?> cases, Function<ChatRequest, AiMessage> answers) throws Exception {
        var saved = measurement(thatResponds(answers).thenRepeats()).measure(cases, MeasurementTest.SETUP);
        List<String> lines = Tables.table(cases, saved, Map.of()).stream().filter(line -> line.startsWith("| ")).toList();
        return lines.subList(1, lines.size()).stream().map(line -> line.split(" \\| "))
                .map(cell -> "%s: %s, %s cancelled".formatted(cell[0].substring(2), cell[4], cell[5])).toList();
    }

    /** Each router by the sentence that only its prompt has; the class desk cancels the swim, or the yoga if it's named. */
    private static Function<ChatRequest, AiMessage> routers(String tutorial, String rival, String ours) {
        return request -> {
            String text = request.messages().toString();
            if (text.contains("The teams:")) {
                return AiMessage.from(text.contains("In case it doesn't belong") ? tutorial
                        : text.contains("List every team") ? "{\"candidates\": [\"" + ours + "\"]}" : rival);
            }
            boolean answered = request.messages().getLast() instanceof ToolExecutionResultMessage;
            boolean classes = text.contains("swimming and fitness classes");
            if (answered || !classes && !text.contains("badminton")) {
                return AiMessage.from("Fine.");
            }
            return AiMessage.from(MockChatModel.toolCall(classes ? "cancel_class" : "cancel_room", Map.of("ref",
                    !classes ? "RM-118" : text.contains("What time is my swimming") ? "none"
                            : text.contains("Take me off") ? "CL-212" : "CL-207")));
        };
    }

    private static Function<ChatRequest, AiMessage> loops(String verdict, String score, String rewritten) {
        String critic = "{\"overpromised\": {\"quote\": \"the\", \"why\": \"x\", \"verdict\": \"%s\"}, "
                + "\"contradicted\": {\"quote\": \"\", \"why\": \"x\", \"verdict\": \"OK\"}}";
        return request -> {
            String text = request.messages().toString();
            return AiMessage.from(text.contains("For each of the two rules") ? critic.formatted(verdict)
                    : text.contains("Give a review score") ? score : rewritten);
        };
    }

    private static String findings(String prompt, Map<String, String> clauses) {
        return clauses.entrySet().stream().filter(one -> prompt.contains(one.getKey())).findFirst()
                .map(one -> "{\"findings\": [{\"clause\": \"%s\", \"problem\": \"x\", \"severity\": \"LOW\"}]}"
                        .formatted(one.getValue())).orElse("{\"findings\": []}");
    }

    private Measurement measurement(MockChatModel model) {
        return new Measurement(model, MeasurementTest.AGENT, folder, () -> { });
    }
}
