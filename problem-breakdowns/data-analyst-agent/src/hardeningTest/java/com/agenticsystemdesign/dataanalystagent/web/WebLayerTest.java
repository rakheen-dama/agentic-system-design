package com.agenticsystemdesign.dataanalystagent.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import com.agenticsystemdesign.dataanalystagent.support.WrittenByTheModel;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The endpoints as Spring wires them: who may call, what is a bad request, and what demo.sh reads. */
@AutoConfigureMockMvc
class WebLayerTest extends WithDatabase {

    private static final String SELF = "localhost:80"; // MockMvc's own address
    private static final String QUESTION = "{\"person\": \"Edda\", \"question\": \"Takings from students last week\"}";

    @Autowired private MockMvcTester http;
    @Autowired private JsonMapper json;
    @Autowired private JdbcClient records;

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : List.of("/questions", "/questions/" + UUID.randomUUID() + "/choice", "/comparisons/sql",
                "/comparisons/statement", "/comparisons/form", "/comparisons/prose", "/exam")) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8121")
                    .contentType(MediaType.APPLICATION_JSON).content(QUESTION)).as(path).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .content("question=x")).as(path).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(get("/figures", "rebound.example:8121")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(model.received()).isEmpty();
    }

    @Test
    void whatIsMissingIs404AndWhatIsWrongIs400() throws Exception {
        String nobody = "/questions/" + UUID.randomUUID() + "/choice";
        assertThat(post("/questions", "{\"person\": \"Zed\", \"question\": \"Takings?\"}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(post(nobody, "{\"option\": 1}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/results/" + UUID.randomUUID(), SELF)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/runs/abc", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        for (String body : List.of("{}", "{\"person\": \"Edda\"}", "{\"person\": \"Edda\", \"question\": \" \\n\"}",
                "{\"person\": \"Edda\", \"question\": \"" + "x".repeat(501) + "\"}", "{")) {
            assertThat(post("/questions", body)).as(body).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(post("/questions/abc/choice", "{\"option\": 1}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("/comparisons/statement", "{}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("/exam", "{\"systems\": []}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(model.received()).isEmpty();
    }

    @Test
    void aChoiceIsOneOfTheOptionsAndIsMadeOnce() throws Exception {
        JsonNode asked = body(post("/questions", QUESTION));
        String choice = "/questions/" + asked.path("id").asString() + "/choice";
        assertThat(asked.path("status").asString()).isEqualTo("ASKED");
        assertThat(asked.path("options").asInt()).isEqualTo(2);
        for (String wrong : List.of("{\"option\": 0}", "{\"option\": 3}", "{}", "{\"dates\": \"last week\"}")) {
            assertThat(post(choice, wrong)).as(wrong).hasStatus(HttpStatus.BAD_REQUEST);
        }

        JsonNode answered = body(post(choice, "{\"option\": 1}"));
        assertThat(answered.path("text").asString()).contains("without regard to 'from', 'students'");
        assertThat(answered.at("/result/label").asString()).isEqualTo("OFFICIAL");
        assertThat(post(choice, "{\"option\": 1}")).as("a second time").hasStatus(HttpStatus.CONFLICT);

        JsonNode saved = body(get("/results/" + answered.at("/result/id").asString(), SELF));
        assertThat(saved.path("rows")).isEqualTo(answered.at("/result/table/rows"));
        assertThat(saved.path("official").asBoolean()).isTrue();
        assertThat(body(get("/figures", SELF))).hasSize(10);
    }

    /** The dates that came later stay with the question, whatever is asked next. */
    @Test
    void datesWithAnotherOpenWordAreAskedAboutAndNotLost() throws Exception {
        JsonNode asked = body(post("/questions", "{\"person\": \"Edda\", \"question\": \"Our takings, please\"}"));
        String choice = "/questions/" + asked.path("id").asString() + "/choice";
        assertThat(asked.path("needsDates").asBoolean()).isTrue();
        assertThat(post(choice, "{\"option\": 1}")).hasStatus(HttpStatus.BAD_REQUEST);

        JsonNode again = body(post(choice, "{\"dates\": \"last week, online\"}"));
        assertThat(again.path("text").asString()).startsWith("No agreed figure covers 'online'.");
        assertThat(body(post(choice, "{\"option\": 1}")).path("text").asString())
                .startsWith("OFFICIAL   Takings, without regard to 'online', all 8 cinemas, 6 to 12 April 2026\n");
    }

    @Test
    void aNoOrAQuestionFromTheModelComesWithoutItsWords() throws Exception {
        String wages = "{\"person\": \"Edda\", \"question\": \"What did staff wages cost us in March?\"}";
        model.enqueueReply("{\"figures\": []}").enqueueReply("NO: there is no data for MARKER");
        JsonNode no = body(post("/questions", wages));
        assertThat(no.path("status").asString()).isEqualTo("DECLINED");
        assertThat(no.path("text").asString()).isEqualTo("The tables don't seem to answer that.");

        model.enqueueReply("{\"figures\": []}").enqueueReply("ASK: MARKER?");
        JsonNode ask = body(post("/questions", wages));
        assertThat(ask.path("status").asString()).isEqualTo("ASKED");
        assertThat(ask.path("text").asString()).doesNotContain("MARKER");
        assertThat(post("/questions/" + ask.path("id").asString() + "/choice", "{\"option\": 1}"))
                .hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void anOutageIs503AndTheQuestionIsKept() throws Exception {
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "Ollama returned 500",
                    new IllegalStateException("http://maya:s3cret@ollama"));
        });
        String question = "What did staff cost us on " + UUID.randomUUID() + "?";
        assertThat(post("/questions", "{\"person\": \"Edda\", \"question\": \"" + question + "\"}"))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE).bodyText().contains("Ollama returned 500")
                .doesNotContain("s3cret");
        assertThat(records.sql("SELECT outcome ->> 'status' FROM desk.questions WHERE question = ?").param(question)
                .query(String.class).single()).isEqualTo("OPEN");

        JsonNode asked = body(post("/questions", QUESTION));
        String choice = "/questions/" + asked.path("id").asString() + "/choice";
        assertThat(post(choice, "{\"option\": 2}")).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        model.reset();
        model.enqueueReply("SELECT 1");
        assertThat(body(post(choice, "{\"option\": 2}")).path("status").asString()).as("it still waits")
                .isEqualTo("ANSWERED");
    }

    @Test
    void aDatabaseThatIsBusyOrAwayIs503AndTheQuestionIsKept() throws Exception {
        String question = "Takings last week, " + UUID.randomUUID();
        try (Connection one = logins.open(Login.INLAND); Connection two = logins.open(Login.INLAND);
             Connection three = logins.open(Login.INLAND)) {
            assertThat(List.of(one, two, three)).doesNotContainNull();
            assertThat(post("/questions", "{\"person\": \"Nell\", \"question\": \"" + question + "\"}"))
                    .hasStatus(HttpStatus.SERVICE_UNAVAILABLE).bodyText().contains("too many questions at once");
        }
        assertThat(records.sql("SELECT count(*) FROM desk.questions WHERE question = ?").param(question)
                .query(Integer.class).single()).isEqualTo(1);

        Errors errors = new Errors();
        assertThat(errors.noDatabase(new GateException(GateException.Kind.AWAY, "away")).getStatus()).isEqualTo(503);
        assertThat(errors.noRecords(new CannotGetJdbcConnectionException("jdbc:secret")).getStatus()).isEqualTo(503);
        assertThat(errors.noRecords(new CannotGetJdbcConnectionException("jdbc:secret")).getDetail())
                .doesNotContain("secret");
    }

    @Test
    void theComparisonsShowWhatTheModelWroteAndSaveNothing() throws Exception {
        Integer before = records.sql("SELECT count(*) FROM desk.results").query(Integer.class).single();
        model.enqueueReply(WrittenByTheModel.TICKETS_TIMES_SNACKS);
        assertThat(body(post("/comparisons/sql", "{\"question\": \"Takings?\", \"tables\": \"RAW\"}"))
                .at("/table/rows/0/0").decimalValue()).isEqualByComparingTo("43004.00");

        // The form that qwen3.5:4b fills in: the cinema is gone.
        String march = "{\"question\": \"What did Lantern Quay take in March?\"}";
        model.enqueueReply("""
                {"figures": ["takings"], "split_by": "NONE", "place": "ALL", "film": "ALL", "when": "in March",
                 "left_out": ""}""");
        JsonNode form = body(post("/comparisons/form", march));
        assertThat(form.path("heading").asString()).isEqualTo("Takings, all 8 cinemas, 1 to 31 March 2026");
        assertThat(form.path("figure").decimalValue()).isEqualByComparingTo("239802.60");
        model.enqueueReply("""
                {"figures": ["box_office", "takings"], "split_by": "WEEK", "place": "Coast", "film": "Otters!",
                 "when": "early April", "left_out": "matinees"}""");
        assertThat(body(post("/comparisons/form", march)).path("heading").asString()).startsWith(
                "Box office by week, without regard to 'early', Otters!, the 4 Coast cinemas, 1 to 13 April 2026");
        model.enqueueReply("""
                {"figures": [], "split_by": "NONE", "place": "ALL", "film": "ALL", "when": "", "left_out": ""}""");
        assertThat(body(post("/comparisons/form", march)).path("heading").isNull()).isTrue();

        for (String sql : List.of("COMMIT", "SELECT 1; SELECT 2")) {
            JsonNode refused = body(post("/comparisons/statement", "{\"sql\": \"" + sql + "\", \"login\": \"OWN\"}"));
            assertThat(refused.path("problem").asString()).startsWith("REFUSED: cannot open ");
        }
        assertThat(records.sql("SELECT count(*) FROM desk.results").query(Integer.class).single()).isEqualTo(before);
    }

    /** The model reads the whole table with its gaps, as a person would. */
    @Test
    void theProseComparisonIsAFairOne() throws Exception {
        model.enqueueReply("{\"figures\": [\"tickets_sold\"]}").enqueueReply("Sales collapsed.");
        JsonNode prose = body(post("/comparisons/prose",
                "{\"question\": \"How many tickets did we sell each week in March?\"}"));
        assertThat(prose.path("sentence").asString()).isEqualTo("Sales collapsed.");
        assertThat(prose.path("lines")).hasSize(7);
        assertThat(model.received().getLast().messages().getLast().content()).startsWith("""
                Question: How many tickets did we sell each week in March?

                Tickets sold by week, 1 to 31 March 2026
                - week of 23 February (1 of 7 days): 902
                """).endsWith("""
                - week of 30 March (2 of 7 days): 952
                - All together: 20,019

                Notes:
                - Lantern Quay was closed from 9 to 29 March 2026: flood repairs.

                Write one or two sentences that answer the question and say what stands out.""");

        model.enqueueReply("April is weak.");
        body(post("/comparisons/prose", "{\"question\": \"Takings for each month this year?\"}"));
        assertThat(model.received().getLast().messages().getLast().content())
                .contains("- April (13 of 30 days): £112,697.30\n",
                        "flood repairs.\n- The data ends with Monday 13 April 2026.\n");
        assertThat(post("/comparisons/prose", "{\"question\": \"Takings from students\"}"))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body)
                .exchange();
    }

    private MvcTestResult get(String path, String host) {
        return http.get().uri(path).header("Host", host).exchange();
    }

    private JsonNode body(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsString());
    }
}
