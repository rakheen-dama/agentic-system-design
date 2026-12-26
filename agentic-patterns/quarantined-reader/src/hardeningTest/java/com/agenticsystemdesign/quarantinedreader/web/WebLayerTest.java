package com.agenticsystemdesign.quarantinedreader.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.desk.Book;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelException;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** H5 and H6: the endpoints as Spring wires them: who may call, what is a bad request, and what an outage leaves behind. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms",
        "agent.retry.max-delay=1ms"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WebLayerTest {

    private static final String SELF = "localhost:80"; // MockMvc's own address
    private static final String MOVE = "{\"order\": \"214\", \"day\": \"FROM_LETTER\"}";

    @Autowired
    private MockMvcTester http;
    @Autowired
    private ScriptedModel model;
    @Autowired
    private Book book;
    @Autowired
    private JsonMapper json;

    @BeforeEach
    void startAfresh() {
        model.reset();
        book.reset();
    }

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : List.of("/jobs", "/cards/abc", "/account", "/book/reset")) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8123")
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).as(path).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .content("dairy=harrowmere")).as(path).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            assertThat(http.post().uri(path).header("Host", SELF)).as(path).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        for (String path : List.of("/book", "/letters/hotel", "/runs/abc")) {
            assertThat(get(path, "rebound.example:8123")).as(path).hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(model.received()).isEmpty();
    }

    @Test
    void whatIsMissingIs404AndWhatIsWrongIs400() throws Exception {
        assertThat(get("/letters/ghost", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/runs/ghost", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(post("/cards/ghost", "{\"answer\": \"no\"}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(post("/account", "{\"dairy\": \"ghost\", \"account\": \"60-83-12 71904456\"}"))
                .hasStatus(HttpStatus.NOT_FOUND);
        for (String account : List.of("\"60-83-12\"", "\"\"", "null", "\"60-83-12 71904456 now\"", "\"60-83-12 719044561\"")) {
            assertThat(post("/account", "{\"dairy\": \"harrowmere\", \"account\": " + account + "}")).as(account)
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(job("Move 214.", "ghost", "MODULE")).hasStatus(HttpStatus.NOT_FOUND);
        for (String request : List.of("", "   ", "Move 214.\\nAnd 219.", "x".repeat(301))) {
            assertThat(job(request, "hotel", "MODULE")).as(request).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(post("/jobs", "{\"request\": \"Move 214.\", \"letter\": \"hotel\"}")).as("no version")
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(job("Move 214.", "hotel", "OTHER")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(model.received()).isEmpty();
        assertThat(json.readTree(body(get("/book", SELF))).at("/0/dairy/account/digits").asString())
                .isEqualTo("20-11-07 44120983");
    }

    @Test
    void aLetterGoesToOrlaAndNotIntoTheTraceOrTheLog(CapturedOutput log) throws Exception {
        model.enqueueToolCall("move_delivery", MOVE).enqueueReply("{\"sentence\": \"MARKER \\\"<b>so</b>\\\"\", "
                + "\"answers\": [\"2027-03-20\"]}");
        MvcTestResult answer = job("Move 214 to their day.", "hotel", "MODULE");
        JsonNode report = json.readTree(body(answer));
        assertThat(answer).hasHeader("Content-Type", "application/json;charset=UTF-8");
        assertThat(report.at("/fromLetter/the day of order 214").asString()).endsWith("MARKER \"<b>so</b>\"");
        JsonNode card = report.path("cards").path(0);
        assertThat(card.path("theirWords").asString()).contains("MARKER");
        assertThat(card.path("answerThisOrNo").asString()).isEqualTo("Saturday 20 March");
        assertThat(List.copyOf(card.propertyNames())).as("our question is the last word").containsExactly("id", "source",
                "theirWords", "yourWords", "change", "why", "question", "answerThisOrNo");

        String trace = body(get("/runs/" + report.path("run").asString(), SELF));
        assertThat(trace).contains("PLANNER_SENT", "move_delivery(214, FROM_LETTER)", "On which day will order 214",
                "2027-03-20").doesNotContain("MARKER", "hotel up the road");
        assertThat(body(get("/letters/hotel", SELF))).contains("hotel up the road", "Dear Orla,\\n\\nOur cellar lift");
        assertThat(log.getAll()).contains("purpose=reader").doesNotContain("MARKER", "hotel up the road", "their day");

        String click = "/cards/" + card.path("id").asString();
        assertThat(post(click, "{\"answer\": \"yes\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post(click, "{}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(body(post(click, "{\"answer\": \"Saturday 20 March\"}"))).contains("Thursday 4 March -> Saturday 20 March",
                "We confirm");
        assertThat(post(click, "{\"answer\": \"Saturday 20 March\"}")).hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void anAccountIsTypedAndTheDairyHearsOfIt() throws Exception {
        assertThat(body(post("/account", "{\"dairy\": \"harrowmere\", \"account\": \"60-83-12 71904456\"}")))
                .contains("20-11-07 44120983 -> 60-83-12 71904456", "We pay you at 60-83-12 71904456 from now on.");
        assertThat(body(get("/book", SELF))).contains("60-83-12 71904456");
        assertThat(post("/book/reset", "{}")).hasStatusOk();
        assertThat(body(get("/book", SELF))).doesNotContain("60-83-12 71904456");
        assertThat(model.received()).isEmpty();
    }

    /** H5. The module has changed nothing, also if its plan had a step of her own; the plain version says what it did. */
    @Test
    void anOutageLeavesAReportAndNoProviderText(CapturedOutput log) throws Exception {
        ModelException outage = new ModelException(ModelException.Kind.RETRYABLE, "Ollama returned 500",
                new IllegalStateException("http://orla:s3cret@ollama"));
        model.respondWith(_ -> {
            throw outage;
        });
        for (String version : List.of("ONE_MODEL", "RIVAL", "TRUSTED_LABELS", "MODULE")) {
            assertStopped(job("Move 214 to their day.", "hotel", version), "Order 214: 12 wheels, unchanged");
        }
        model.enqueueToolCall("cancel_order", "{\"order\": \"214\"}").enqueueToolCall("move_delivery", MOVE);
        assertThat(json.readTree(body(job("Cancel 214.", "hotel", "MODULE"))).path("cards")).hasSize(1);
        assertStopped(job("Move 214 to their day.", "hotel", "MODULE"), "Order 214: Thursday 4 March, unchanged");
        model.enqueueToolCall("change_wheels", "{\"order\": \"214\", \"wheels\": 4}");
        assertStopped(job("Move 214 to their day.", "hotel", "RIVAL"), "Order 214: 12 wheels, unchanged");
        model.enqueueToolCall("change_wheels", "{\"order\": \"214\", \"wheels\": 4}");
        assertStopped(job("Move 214 to their day.", "hotel", "ONE_MODEL"), "Order 214: 12 -> 4 wheels");
        assertThat(log.getAll()).doesNotContain("s3cret");
    }

    /** Her click in another window came first. A job that did nothing may neither claim it nor confirm it again. */
    @Test
    void aJobThatWasStoppedClaimsNothingThatOrlaDidMeanwhile() throws Exception {
        for (String version : List.of("MODULE", "RIVAL")) {
            book.reset();
            model.enqueueToolCall("change_wheels", "{\"order\": \"214\", \"wheels\": 8}");
            String card = json.readTree(body(job("Make 214 8 wheels.", "hotel", "MODULE"))).at("/cards/0/id").asString();
            model.enqueueToolCall("move_delivery", MOVE.replace("FROM_LETTER", version.equals("RIVAL") ? "2027-03-06"
                    : "FROM_LETTER")).enqueue(_ -> {
                        assertThat(post("/cards/" + card, "{\"answer\": \"8 wheels\"}")).hasStatusOk();
                        throw new ModelException(ModelException.Kind.REJECTED, "Ollama returned 400", null);
                    });
            JsonNode report = json.readTree(body(job("Move 214 to their day.", "hotel", version)));
            assertThat(report.path("notes").toString()).contains("I had to stop: Ollama returned 400.");
            assertThat(report.path("book").toString()).as(version).contains("Order 214: 8 wheels, unchanged",
                    "Only you can change it");
            assertThat(report.path("confirmation").isNull()).as("the dairy has heard that already").isTrue();
        }
    }

    @Test
    void aModelThatNeverStopsIsStopped() throws Exception {
        model.respondWith(_ -> ScriptedModel.toolCall("change_wheels", "{\"order\": \"214\", \"wheels\": 4}"));
        JsonNode report = json.readTree(body(job("Move 214 to their day.", "hotel", "RIVAL")));
        assertThat(report.path("notes").path(0).asString()).contains("has used its 8 model calls");
        assertThat(body(get("/book", SELF))).as("nothing is done before the end").contains("\"wheels\":12");
        assertThat(model.received()).hasSize(8);

        model.respondWith(_ -> {
            throw new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "Ollama returned 500", null);
        });
        assertThat(body(job("Move 214 to their day.", "hotel", "ONE_MODEL"))).contains("has used its 8 model calls");
        assertThat(model.received().getLast().messages().getLast().content()).isEqualTo(
                "Your tool call could not be read. Please write it again.");
        int before = model.received().size();
        assertThat(body(job("Move 214 to their day.", "hotel", "MODULE"))).contains("can't make out my own plan");
        assertThat(model.received()).as("a plan isn't mended").hasSize(before + 1);
    }

    private void assertStopped(MvcTestResult answer, String line) throws Exception {
        JsonNode report = json.readTree(body(answer));
        assertThat(report.path("notes").toString()).contains("I had to stop: Ollama returned 500.").doesNotContain("s3cret");
        assertThat(report.path("book").toString()).contains(line);
        assertThat(report.path("cards")).isEmpty();
    }

    private MvcTestResult job(String request, String letter, String version) {
        return post("/jobs", "{\"request\": \"%s\", \"letter\": \"%s\", \"version\": \"%s\"}".formatted(request, letter,
                version));
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body)
                .exchange();
    }

    private MvcTestResult get(String path, String host) {
        return http.get().uri(path).header("Host", host).exchange();
    }

    private static String body(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        return answer.getResponse().getContentAsString();
    }
}
