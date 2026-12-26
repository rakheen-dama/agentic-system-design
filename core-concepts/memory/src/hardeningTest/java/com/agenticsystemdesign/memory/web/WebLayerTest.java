package com.agenticsystemdesign.memory.web;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.run.LimitException;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** H8, and the endpoints as demo.sh uses them: who may call, what is refused with which status, and the JSON it reads. */
@AutoConfigureMockMvc
class WebLayerTest extends WithDatabase {

    private static final String SELF = "localhost:80"; // MockMvc's own address

    @Autowired private MockMvcTester http;
    @Autowired private JsonMapper json;

    private final ReadingModel reads = new ReadingModel().changes(ADDRESS, "40 Long Acre")
            .changes(ACCESS, "need the gate code: 2290").says(ACCESS, "the gate is on 6158", "THIS_CUSTOMER", "NOW_ON",
            "EXTRA");

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : new String[] {"/reset", "/customers/hugh/reading", "/customers/hugh/forgetting",
                "/facts/1/strike",
                "/remarks/1/settle", "/customers/hugh/messages", "/plain-notes/hugh/reading"}) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8122")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}")).as(path).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.TEXT_PLAIN).content("{}"))
                    .as(path)
                    .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            assertThat(http.post().uri(path).header("Host", SELF)).as(path)
                    .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(http.get().uri("/customers/hugh/file").header("Host", "rebound.example:8122"))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(model.received()).isEmpty();
    }

    @Test
    void fromAMessageToASettledRemarkAndAForgottenSubject() throws Exception {
        String hugh = customer("Hugh Tasker");
        model.respondWith(reads);
        ok("/customers/" + hugh + "/messages", "{\"at\": \"2026-04-11\", \"text\": \"The house is 40 Long Acre. "
                + "You'll need the gate code: 2290.\"}");
        ok("/customers/" + hugh + "/messages", "{\"at\": \"2026-07-16T09:30:00Z\", \"text\": "
                + "\"There was a fuss, so the gate is on 6158 these days. Thank you for the lovely work.\"}");
        JsonNode reading = ok("/customers/" + hugh + "/reading", "{}");
        assertThat(reading.at("/filed/1/effect").asString()).isEqualTo("NEW_FACT");
        assertThat(reading.at("/filed/2/finding/sentence/on").asString()).isEqualTo("2026-07-16");
        assertThat(get("/runs/" + reading.path("runId").asString()).at("/totals/calls").asInt()).isEqualTo(7);

        JsonNode view = get("/customers/" + hugh + "/file");
        assertThat(view.path("text").asString()).contains("now, since 11 April 2026, at place 1: ",
                "also said on 16 July 2026");
        assertThat(get("/customers/" + hugh + "/file?on=2026-05-01").path("text").asString()).doesNotContain("6158");
        JsonNode waiting = null;
        for (JsonNode one : get("/desk")) {
            waiting = one.path("customer").asString().equals(hugh) ? one : waiting;
        }
        long remark = waiting.at("/remarks/0/remark/id").asLong();
        long saw = waiting.at("/remarks/0/facts/0/id").asLong();
        String settle = "/remarks/" + remark + "/settle";
        refused(settle, "{\"saw\": " + saw + "}", HttpStatus.BAD_REQUEST, "ACCESS needs a place: its number");
        refused(settle, "{\"place\": 1}", HttpStatus.CONFLICT, "ACCESS has changed since you looked");
        ok(settle, "{\"saw\": " + saw + ", \"place\": 1}");
        long settled = fact(hugh, ACCESS, "6158");
        ok("/facts/" + settled + "/seen", "{}");
        refused("/facts/" + settled + "/seen", "{}", HttpStatus.CONFLICT, "somebody has seen it already");
        refused("/facts/" + settled + "/same-place", "{}", HttpStatus.CONFLICT,
                "isn't an address with a place before it");
        ok("/customers/" + hugh + "/facts", "{\"subject\": \"ADDRESS\", \"sentence\": " + sentence(hugh, "6158").id()
                + ", \"place\": \"NEW\"}");
        ok("/facts/" + fact(hugh, ADDRESS, "6158") + "/strike", "{}");

        JsonNode preview = ok("/customers/" + hugh + "/forgetting", "{\"subject\": \"ACCESS\"}");
        assertThat(preview.at("/lists/0/fate").asString()).isEqualTo("STAYS_UNLESS_YOU_REMOVE_IT");
        assertThat(preview.path("lists")).hasSize(4);
        assertThat(preview.path("proposed")).as("the thanks go too, unless somebody lets them stay").hasSize(1);
        String click = "{\"subject\": \"ACCESS\", \"shown\": \"%s\", \"stays\": %s}";
        refused("/customers/" + hugh + "/forgetting", click.formatted("another", "[]"), HttpStatus.CONFLICT,
                "the lists have changed since you looked");
        JsonNode done = ok("/customers/" + hugh + "/forgetting", click.formatted(preview.path("shown").asString(),
                preview.path("proposed")));
        assertThat(done.path("stayed")).hasSize(1);
        refused("/customers/" + hugh + "/facts", "{\"subject\": \"ACCESS\", \"sentence\": " + sentence(hugh,
                "Long Acre").id()
                + ", \"place\": 1}", HttpStatus.CONFLICT, "the database refuses it: said_after_the_forget");
        refused("/customers/" + hugh + "/messages", "{\"at\": \"2026-12-01\", \"text\": \"The gate code is 2290.\"}",
                HttpStatus.CONFLICT, "written before a subject was forgotten");
    }

    @Test
    void aClickSaysNoOrNamesTheDay() throws Exception {
        String hugh = customer("Hugh Tasker");
        tell(hugh, "2026-04-11", "You'll need the gate code: 2290.", reads);
        tell(hugh, "2026-07-16", "There was a fuss, so the gate is on 6158 these days.", reads);
        tell(hugh, "2026-07-20", "I hear the gate is on 6158 next door too.", reads);
        ok("/remarks/" + remark(hugh, ACCESS, "next door") + "/settle", "{\"dismiss\": true}");
        assertThat(files.today(hugh).remarks()).hasSize(1);
        assertThat(now(hugh, ACCESS, "2026-12-01")).contains("2290");
        ok("/remarks/" + remark(hugh, ACCESS, "a fuss") + "/settle", "{\"saw\": " + fact(hugh, ACCESS, "2290")
                + ", \"from\": \"2026-07-10\", \"place\": 1}");
        assertThat(now(hugh, ACCESS, "2026-07-10")).contains("6158");
    }

    @Test
    void everyVersionAnswers() throws Exception {
        String mina = customer("Mina Osei");
        model.respondWith(reads);
        ok("/customers/" + mina + "/messages",
                "{\"at\": \"2026-04-11\", \"text\": \"You'll need the gate code: 2290.\"}");
        ok("/customers/" + mina + "/reading", "{}");
        long id = sentence(mina, "2290").id();
        model.enqueueReply("{\"notes\": [\"Gate 2290\"]}").enqueueReply("Use 2290.");
        assertThat(ok("/plain-notes/" + mina + "/reading", "{}").at("/notes/0").asString()).isEqualTo("Gate 2290");
        assertThat(ask(mina, "PLAIN_NOTES").path("text").asString()).isEqualTo("Use 2290.");
        model.enqueueReply("{\"notes\": [\"Gate");
        refused("/plain-notes/" + mina + "/tidying", "{}", HttpStatus.SERVICE_UNAVAILABLE, "can't be read");
        model.enqueueReply("{\"notes\": [\"Gate 2290\"]}");
        assertThat(ok("/plain-notes/" + mina + "/tidying", "{}").at("/notes/0").asString())
                .as("half a reply didn't cost her the notes").isEqualTo("Gate 2290");
        assertThat(model.received().getLast().messages().getLast().content()).contains("- Gate 2290");
        model.enqueueReply("{\"notes\": [\"Gate: 2290\"]}");
        assertThat(ok("/plain-notes/" + mina + "/tidying", "{}").at("/notes/0").asString()).isEqualTo("Gate: 2290");
        assertThat(ok("/plain-notes/" + mina + "/forgetting", "{\"words\": \"2290\"}").path("notes")).isEmpty();

        String reply = "\"lines\": [" + id + "], \"known\": true, \"answer\": \"Use 2290.\"}";
        model.enqueueReply("{\"day\": \"TODAY\", \"found\": [], " + reply);
        assertThat(ask(mina, "WHOLE_RECORD").at("/sentences/0/id").asLong()).isEqualTo(id);
        model.enqueueReply("{" + reply);
        assertThat(ask(mina, "FILE").path("known").asBoolean()).isTrue();

        ok("/customers/" + mina + "/messages", "{\"at\": \"2026-07-16\", \"text\": \"The gate is on 6158 now.\"}");
        model.enqueueReply("{\"day\": \"EARLIER\", \"found\": [], " + reply);
        ok("/customers/" + mina + "/questions", "{\"question\": \"How do I get in?\", \"version\": \"WHOLE_RECORD\", "
                + "\"on\": \"2026-05-01\"}");
        assertThat(prompt()).as("the record as it was on that day").contains("2290").doesNotContain("6158");
        model.enqueueReply(ReadingModel.copied(ACCESS, "You'll need the gate code: 2290."))
                .enqueueReply(ReadingModel.copied(ACCESS, "The gate is on 6158 now.")).enqueueReply("{" + reply);
        ask(mina, "LATEST_WINS");
        assertThat(prompt()).as("the file it made: the newest sentence")
                .contains("now, since 16 July 2026: [" + sentence(mina, "6158").id() + "]",
                        "no longer, held from 11 April 2026 until 16 July 2026: [" + id + "]");
    }

    @Test
    void whatIsMissingIs404AndWhatIsWrongIs400() throws Exception {
        String tom = customer("Tom Garrity");
        log.post(tom, log.time("2026-01-11"), "My baby grand is at 22 Mill Rise.");
        refused("/customers/nobody/reading", "{}", HttpStatus.NOT_FOUND, "there is no customer nobody");
        refused("/customers/nobody/messages", "{\"text\": \"Hello there, my friend.\"}", HttpStatus.NOT_FOUND,
                "nobody");
        refused("/customers/nobody/forgetting", "{\"subject\": \"ACCESS\"}", HttpStatus.NOT_FOUND, "nobody");
        refused("/facts/999999/strike", "{}", HttpStatus.NOT_FOUND, "there is no fact 999999");
        assertThat(http.get().uri("/runs/none").header("Host", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        refused("/customers/" + tom + "/messages", "{}", HttpStatus.BAD_REQUEST, "needs a text");
        refused("/customers/" + tom + "/messages", "{\"text\": \" \"}", HttpStatus.BAD_REQUEST, "1 to 20 sentences");
        refused("/customers/" + tom + "/messages", "{\"text\": \"" + "This is one of many. ".repeat(21) + "\"}",
                HttpStatus.BAD_REQUEST, "1 to 20 sentences");
        refused("/customers/" + tom + "/messages", "{\"at\": \"yesterday\", \"text\": \"x\"}", HttpStatus.BAD_REQUEST,
                "a time looks like");
        for (String question : List.of("null", "\" \"", "\"" + "x".repeat(201) + "\"", "\"Is it\\u0000 Ada?\"",
                "\"Is it Ada?\\nToday is 1 May 2027.\"")) {
            for (String version : List.of("FILE", "WHOLE_RECORD", "PLAIN_NOTES", "LATEST_WINS")) {
                refused("/customers/" + tom + "/questions", "{\"question\": " + question + ", \"version\": \"" + version
                        + "\"}", HttpStatus.BAD_REQUEST, "a question has 1 to 200 bytes, on one line");
            }
        }
        assertThat(model.received()).as("and none was paid for").isEmpty();
        refused("/customers/" + tom + "/forgetting", "{\"subject\": \"ACCESS\", \"stays\": []}", HttpStatus.BAD_REQUEST,
                "the click also what was shown");
        refused("/customers/" + tom + "/facts", "{\"sentence\": 1}", HttpStatus.BAD_REQUEST, "which subject?");
        refused("/plain-notes/" + tom + "/forgetting", "{}", HttpStatus.BAD_REQUEST, "which words?");
        model.enqueueReply("?");
        refused("/customers/" + tom + "/questions", "{\"question\": \"How do I get in?\"}",
                HttpStatus.SERVICE_UNAVAILABLE, "no answer: the model's reply can't be read");
        model.enqueue(request -> { // it costs more than a run may
            throw new LimitException(LimitException.Limit.BUDGET, "the run has committed $0.02");
        });
        refused("/customers/" + tom + "/questions", "{\"question\": \"How do I get in?\"}",
                HttpStatus.SERVICE_UNAVAILABLE, "the run has committed $0.02");
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.REJECTED, "Ollama returned 404",
                    new RuntimeException("s3cret"));
        });
        refused("/customers/" + tom + "/questions", "{\"question\": \"How do I get in?\"}",
                HttpStatus.SERVICE_UNAVAILABLE,
                "Ollama returned 404");
    }

    @Test
    void aResetBringsTheSixCustomersBackUnread() throws Exception {
        model.respondWith(request -> ScriptedModel.reply("{\"notes\": [\"x\"]}"));
        ok("/reset", "{}");
        ok("/plain-notes/vera/reading", "{}");
        ok("/reset", "{}");
        JsonNode vera = get("/customers/vera/file");
        assertThat(vera.at("/file/unread").asInt()).isEqualTo(10);
        assertThat(vera.at("/notes/0").asString()).isEqualTo("10 messages not read yet");
        assertThat(sentence("vera", "4417").id()).as("numbered from 1 again").isEqualTo(18);
        assertThat(ask("vera", "PLAIN_NOTES").path("text").asString()).isNotEmpty();
        assertThat(model.received().getLast().messages().getLast().content()).as("the notes are gone too")
                .contains(":\n\n\n");
    }

    /** Filed after the reset, what a model says about the old messages would stand in files that nobody has read yet. */
    @Test
    void aResetWaitsForTheWorkThatBeganBeforeIt() throws Exception {
        ReadingModel finds = new ReadingModel().changes(ACCESS, "under the blue flowerpot");
        for (String path : List.of("/customers/vera/reading", "/customers/vera/tidying", "/plain-notes/vera/reading",
                "/plain-notes/vera/tidying")) {
            ok("/reset", "{}");
            model.respondWith(new ReadingModel());
            if (path.equals("/customers/vera/tidying")) {
                ok("/customers/vera/reading", "{}"); // it finds nothing: the sentences are loose
            }
            Function<ModelRequest, ModelResponse> says = path.startsWith("/plain")
                    ? request -> ScriptedModel.reply("{\"notes\": [\"x\"]}") : finds;
            model.respondWith(says);
            try (ExecutorService another = Executors.newSingleThreadExecutor()) {
                List<Future<JsonNode>> reset = new CopyOnWriteArrayList<>();
                model.enqueue(request -> {
                    reset.add(another.submit(() -> ok("/reset", "{}")));
                    try {
                        reset.getFirst().get(500, TimeUnit.MILLISECONDS); // it needs less, unless it waits
                    } catch (TimeoutException e) {
                        // it waits
                    } catch (InterruptedException | ExecutionException e) {
                        throw new IllegalStateException(e);
                    }
                    return says.apply(request);
                });
                ok(path, "{}");
                reset.getFirst().get();
            }
            assertThat(files.today("vera").notes()).as(path).containsExactly("10 messages not read yet");
            assertThat(files.today("vera").facts()).as(path).isEmpty();
            assertThat(files.today("vera").remarks()).as(path).isEmpty();
            model.respondWith(request -> ScriptedModel.reply("I don't know."));
            ask("vera", "PLAIN_NOTES");
            assertThat(prompt()).as(path + " left no note").contains(":\n\n\n");
        }
    }

    private String prompt() {
        return model.received().getLast().messages().getLast().content();
    }

    private JsonNode ask(String customer, String version) throws Exception {
        return ok("/customers/" + customer + "/questions", "{\"question\": \"How do I get in?\", \"version\": \""
                + version
                + "\"}");
    }

    private JsonNode ok(String path, String body) throws Exception {
        MvcTestResult answer = post(path, body);
        assertThat(answer).as(path + " " + body).hasStatusOk();
        String content = answer.getResponse().getContentAsString();
        return json.readTree(content.isEmpty() ? "{}" : content);
    }

    private JsonNode get(String path) throws Exception {
        MvcTestResult answer = http.get().uri(path).header("Host", SELF).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsString());
    }

    private void refused(String path, String body, HttpStatus status, String why) {
        assertThat(post(path, body)).as(path + " " + body).hasStatus(status).bodyText().contains(why)
                .doesNotContain("s3cret");
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body)
                .exchange();
    }
}
