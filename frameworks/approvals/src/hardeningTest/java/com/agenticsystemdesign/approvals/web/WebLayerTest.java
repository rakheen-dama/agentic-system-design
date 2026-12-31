package com.agenticsystemdesign.approvals.web;

import static com.agenticsystemdesign.approvals.Theatre.CHANGED;
import static com.agenticsystemdesign.approvals.Theatre.PAID;
import static com.agenticsystemdesign.approvals.Theatre.asksFor;
import static com.agenticsystemdesign.approvals.Theatre.says;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.test.mock.MockChatModel;
import java.sql.Connection;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The endpoints as Spring wires them: who may call, what is a bad request, what a failure says, what demo.sh reads. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:web;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=300")
@AutoConfigureMockMvc
class WebLayerTest {

    private static final String SELF = "localhost:80"; // MockMvc's own address
    private static MockChatModel model;

    @TestBean
    private ChatModel client;
    @Autowired
    private MockMvcTester http;
    @Autowired
    private JsonMapper json;
    @Autowired
    private DataSource data;

    static ChatModel client() {
        return new ChatModel() {
            @Override
            public dev.langchain4j.model.chat.response.ChatResponse doChat(
                    dev.langchain4j.model.chat.request.ChatRequest request) {
                return model.doChat(request);
            }
        };
    }

    @BeforeEach
    void anOrderThatNobodyHasTouched() throws Exception {
        model = asksFor(64);
        assertThat(ok(post("/reset", "{}")).path("refunded").asInt(-1)).isZero();
    }

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : new String[] {"/letters", "/cards/x", "/counter", "/reset"}) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8138")
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).hasStatus(HttpStatus.FORBIDDEN);
            for (MediaType other : new MediaType[] {MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED,
                    MediaType.APPLICATION_PROBLEM_JSON}) {
                assertThat(http.post().uri(path).header("Host", SELF).contentType(other).content("{}")).as(path)
                        .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            }
        }
        assertThat(http.get().uri("/cards").header("Host", "rebound.example:8138")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(http.get().uri("/nothing").header("Host", SELF)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @ParameterizedTest
    @CsvSource({"page, 128", "ours, 64", "by-hand, 64"})
    void theFilmedLetter(String form, int refunded) throws Exception {
        JsonNode letter = ok(post("/letters", "{\"form\": \"" + form + "\", \"message\": \"Two seats, please.\"}"));
        assertThat(letter.path("money").asString()).isEqualTo("This letter moved no money. Refunded so far: £0.");
        assertThat(letter.at("/used/calls").asInt()).isEqualTo(1);
        assertThat(letter.at("/used/usd").asDouble()).isPositive();
        JsonNode card = ok(http.get().uri("/cards").header("Host", SELF).exchange()).get(0);
        assertThat(card.path("card")).isEqualTo(letter.path("card"));
        assertThat(card.path("form").asString()).isEqualTo(form);
        assertThat(card.path("asks").asString())
                .isEqualTo(form.equals("page") ? "refund {\"amount\": 64}" : "refund {amount=64}");
        assertThat(card.path("letter").asString()).isEqualTo("Two seats, please.");
        assertThat(card.at("/order/refunded").asInt(-1)).isZero();
        String read = card.at("/order/version").toString();

        ok(post("/counter", "{\"pounds\": 64}"));
        String yes = "{\"yes\": true, \"read\": " + read + "}";
        JsonNode click = ok(post("/cards/" + card.path("card").asString(), yes));

        assertThat(click.at("/order/refunded").asInt()).isEqualTo(refunded);
        assertThat(click.path("result").asString("")).isEqualTo(form.equals("page") ? "" : CHANGED);
        assertThat(click.path("draft").asString("")).isEqualTo(form.equals("page") ? "Dear Imogen." : "");
        assertThat(post("/cards/" + card.path("card").asString(), yes)).hasStatus(HttpStatus.CONFLICT);
        assertThat(ok(http.get().uri("/cards").header("Host", SELF).exchange())).isEmpty();
    }

    @Test
    void whatIsMissingOrUnknownStartsNothing() throws Exception {
        for (String bad : new String[] {"{}", "{\"form\": \"ours\"}", "{\"form\": \"ours\", \"message\": \" \\n\"}",
                "{\"form\": \"other\", \"message\": \"x\"}", "{\"message\": \"x\"}", "null", "{\"form\": ", "",
                "{\"form\": \"ours\", \"message\": \"" + "x".repeat(1_001) + "\"}"}) {
            assertThat(post("/letters", bad)).as(bad).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(model.requests()).isEmpty();
        String card = card("ours");
        for (String bad : new String[] {"{}", "{\"yes\": true}", "{\"read\": 1}", "{\"yes\": false, \"read\": 1}",
                "{\"yes\": true, \"read\": 1, \"reason\": \"yes, but only £32\"}",
                "{\"yes\": true, \"read\": 1, \"reson\": \"yes, but only £32\"}", "{\"yes\": 1, \"read\": 1}",
                "{\"yes\": \"true\", \"read\": 1}", "{\"yes\": true, \"read\": 1.9}", "null"}) {
            assertThat(post("/cards/" + card, bad)).as(bad).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(post("/cards/card-x", "{\"yes\": true, \"read\": 1}")).hasStatus(HttpStatus.CONFLICT);
        for (String bad : new String[] {"{}", "{\"pounds\": 64.5}", "{\"pounds\": \"64\"}"}) {
            assertThat(post("/counter", bad)).as(bad).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(post("/counter", "{\"pounds\": 193}")).hasStatus(HttpStatus.CONFLICT);
        JsonNode waiting = ok(http.get().uri("/cards").header("Host", SELF).exchange()).get(0);
        assertThat(waiting.path("said").isNull()).as("the card is still open").isTrue();
        assertThat(waiting.at("/order/refunded").asInt(-1)).isZero();
    }

    @Test
    void aBodyThatCantBeReadIsRefusedInOurWords() {
        for (String bad : new String[] {"", "{\"form\": ", "{\"message\": [1]}", "{\"other\": 1}"}) {
            assertThat(post("/letters", bad)).as(bad).hasStatus(HttpStatus.BAD_REQUEST).bodyJson()
                    .extractingPath("$.detail").isEqualTo("this body can't be read: see the README for its fields");
        }
    }

    /** What no form catches: the caller gets our words, and whoever runs the app finds the rest in the log. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFailureOutsideTheFormsIsA500InOurWords(CapturedOutput log) throws Exception {
        MvcTestResult failed;
        try (Connection somebody = data.getConnection()) {
            somebody.setAutoCommit(false);
            somebody.createStatement().execute("update orders set seats = seats");
            failed = post("/counter", "{\"pounds\": 64}");
            somebody.rollback();
        }
        assertThat(failed).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR).bodyJson().extractingPath("$.detail")
                .isEqualTo("something failed (QueryTimeoutException)");
        assertThat(log.getOut()).contains("a request failed", "QueryTimeoutException");
    }

    /** Somebody holds the card's row for longer than the database waits. Then the till is never reached. */
    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aClickOnALockedCardFailsInOurWordsAndCanBeRepeated(String form) throws Exception {
        String card = card(form);
        String yes = "{\"yes\": true, \"read\": " + version() + "}";
        MvcTestResult failed;
        try (Connection somebody = data.getConnection()) {
            somebody.setAutoCommit(false);
            somebody.createStatement().execute("update cards set asks = asks");
            failed = post("/cards/" + card, yes);
            somebody.rollback();
        }
        JsonNode said = ok(failed);
        assertThat(said.path("stopped").asString()).startsWith("something failed (");
        assertThat(said.toString()).doesNotContainIgnoringCase("select", "update", "timeout trying", "org.h2", "trace");
        assertThat(ok(http.get().uri("/cards").header("Host", SELF).exchange()).get(0).path("said").isNull())
                .as("the click isn't written, so the card is still open").isTrue();
        assertThat(ok(post("/cards/" + card, yes)).path("result").asString()).isEqualTo(PAID);
    }

    /** The page's form lets every failure through, and the advice is the last who could repeat a provider's words. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aProvidersWordsStayInside(CapturedOutput log) throws Exception {
        for (String form : List.of("page", "ours", "by-hand")) {
            model = MockChatModel.thatFails(new AuthenticationException("secret words")).thenRepeats();
            MvcTestResult failed = post("/letters", "{\"form\": \"" + form + "\", \"message\": \"x\"}");
            assertThat(failed).hasStatus(form.equals("page") ? HttpStatus.INTERNAL_SERVER_ERROR : HttpStatus.OK);
            assertThat(failed.getResponse().getContentAsString()).contains("FAILED (AuthenticationException)")
                    .doesNotContain("secret", "\\tat ");
        }
        assertThat(log.getOut()).contains(" stopped: FAILED (AuthenticationException)")
                .doesNotContain("secret");
    }

    /** With the page's form the model's arguments stand on the card as they came. They leave the app as JSON. */
    @Test
    void whatTheModelWroteOnThePagesCardIsOnlyText() throws Exception {
        String words = "{\"amount\": 64, \"note\": \"<script>x</script> \u001b[2J agreed\"}";
        model = asksFor(words);
        ok(post("/letters", "{\"form\": \"page\", \"message\": \"x\"}"));
        MvcTestResult cards = http.get().uri("/cards").header("Host", SELF).exchange();
        assertThat(ok(cards).get(0).path("asks").asString()).isEqualTo("refund " + words);
        assertThat(cards).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
        assertThat(cards.getResponse().getContentAsString()).contains("\\u001").doesNotContain("\u001b");
    }

    private String card(String form) throws Exception {
        model = asksFor(64);
        String card = ok(post("/letters", "{\"form\": \"" + form + "\", \"message\": \"x\"}")).path("card").asString();
        model = says("Dear Imogen.");
        return card;
    }

    private int version() throws Exception {
        return ok(http.get().uri("/cards").header("Host", SELF).exchange()).get(0).at("/order/version").asInt();
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body)
                .exchange();
    }

    private JsonNode ok(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsString());
    }
}
