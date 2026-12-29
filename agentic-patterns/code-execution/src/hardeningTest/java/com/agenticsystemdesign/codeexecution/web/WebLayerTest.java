package com.agenticsystemdesign.codeexecution.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.gateway.GatewayConfig;
import com.agenticsystemdesign.codeexecution.gateway.ModelException;
import com.agenticsystemdesign.codeexecution.gateway.ScriptedModel;
import com.agenticsystemdesign.codeexecution.sandbox.Docker;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/** The endpoints as Spring wires them: who may call, what is a bad request, and what demo.sh prints. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms", "agent.retry.max-delay=1ms",
        "sandbox.docker=no-such-docker"})
@AutoConfigureMockMvc
class WebLayerTest {

    private static final String SELF = "localhost:80"; // MockMvc's own address

    @Autowired
    private MockMvcTester http;
    @Autowired
    private GatewayConfig.Models models;
    @Autowired
    private JsonMapper json;
    private ScriptedModel model;

    /** A mock server has no port, so nobody else tells Docker that programs may run. */
    @BeforeAll
    static void open(@Autowired Docker docker) {
        assertThatThrownBy(() -> docker.open("test")).hasMessage("there is no command \"no-such-docker\" here");
    }

    @BeforeEach
    void forgetTheScript() {
        model = (ScriptedModel) models.apply(1);
        model.reset();
    }

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : new String[] {"/questions", "/programs", "/escapes"}) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8124").contentType(MediaType.APPLICATION_JSON)
                    .content("{}")).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .content("question=x")).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.TEXT_PLAIN).content("{}"))
                    .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(http.get().uri("/runs/x").header("Host", "rebound.example:8124")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(http.get().uri("/runs/x").header("Host", SELF)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void whatIsMissingOrTooLongIsABadRequest() {
        for (String bad : new String[] {"{}", question("", "PLAIN"), question("x".repeat(301), "PLAIN"),
                question("two\nlines", "PLAIN"), "{\"question\": \"x\"}", "{\"question\": \"x\", \"version\": \"OTHER\"}"}) {
            assertThat(post("/questions", bad)).as(bad).hasStatus(HttpStatus.BAD_REQUEST);
        }
        for (String bad : new String[] {"{}", "{\"program\": \" \"}", "{\"program\": \"" + "x".repeat(8_001) + "\"}"}) {
            assertThat(post("/programs", bad)).hasStatus(HttpStatus.BAD_REQUEST);
        }
        for (String bad : new String[] {"{}", "{\"name\": \"LEAK\"}", "{\"name\": \"../x\", \"container\": \"PLAIN\"}",
                "{\"name\": \"LEAK\", \"container\": \"HOST\"}"}) {
            assertThat(post("/escapes", bad)).as(bad).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(model.received()).isEmpty();
    }

    @Test
    void aQuestionGoesToItsVersionAndTheAnswerIsTheReport() throws Exception {
        model.enqueueReply("```sql\n" + Shop.recorded("query.sql") + "\n```");
        String answer = body(post("/questions", question(Shop.QUESTION, "QUERY")));
        assertThat(answer).startsWith("Returned by the query, not checked:\n  | id | day | customer | minutes_late\n")
                .contains("  | 5350 | 2027-03-24 | Kit Birch | 54\n", "  | 9 rows\nCounted by us: it ran on a copy of March's "
                        + "400 deliveries and 100 customers.\nThe query, 8 lines:\n");
        String run = answer.substring(answer.indexOf("/runs/")).strip();
        assertThat(json.readTree(body(http.get().uri(run).header("Host", SELF).exchange())).at("/totals/calls").asInt())
                .isEqualTo(1);

        model.enqueueReply("Nobody.");
        assertThat(body(post("/questions", question("Zoë?", "PLAIN")))).startsWith("The model says, not checked:\n  | Nobody.\n");
        assertThat(model.received().getLast().messages().getLast().content()).isEqualTo("Ines: Zoë?");

        model.enqueueToolCall("list_deliveries", "{\"first_day\": \"2027-03-01\", \"last_day\": \"2027-03-31\"}")
                .enqueueReply("Eight.");
        assertThat(body(post("/questions", question("Who?", "PLAIN")))).as("its window has room for the whole month")
                .contains("  | Eight.\nCounted by us: it read 400 of March's 400 deliveries");

        model.enqueueReply("```python\nprint(1)\n```");
        assertThat(body(post("/questions", question("Who?", "PROGRAM")))).startsWith("""
                Try 1 stopped: no sandbox
                  | there is no command "no-such-docker" here
                No answer: without a sandbox no program runs. Start Docker, and ask again.
                """);
        assertThat(body(post("/programs", "{\"program\": \"print(1)\"}"))).isEqualTo("""
                Stopped: no sandbox
                  | there is no command "no-such-docker" here
                """);
        assertThat(body(post("/escapes", "{\"name\": \"LEAK\", \"container\": \"PLAIN\"}"))).isEqualTo("""
                No stranger, so the program didn't run. The reason:
                  | there is no command "no-such-docker" here
                """);
    }

    @Test
    void anOutageIsNoAnswer() {
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "Ollama returned 500", null);
        });
        for (String version : new String[] {"PLAIN", "QUERY", "PROGRAM"}) {
            assertThat(post("/questions", question("Who?", version))).hasStatus(HttpStatus.SERVICE_UNAVAILABLE).bodyText()
                    .contains("Ollama returned 500");
        }
        assertThat(model.received()).as("three tries each, and no more").hasSize(9);
    }

    private static String question(String question, String version) {
        return "{\"question\": \"" + question.replace("\n", "\\n") + "\", \"version\": \"" + version + "\"}";
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private static String body(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        return answer.getResponse().getContentAsString();
    }
}
