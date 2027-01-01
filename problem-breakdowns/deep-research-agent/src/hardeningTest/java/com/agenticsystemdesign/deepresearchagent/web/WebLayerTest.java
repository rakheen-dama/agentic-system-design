package com.agenticsystemdesign.deepresearchagent.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.Replies;
import com.agenticsystemdesign.deepresearchagent.WithDatabase;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The endpoints as Spring wires them: who may call, and what is a bad request. */
@AutoConfigureMockMvc
class WebLayerTest extends WithDatabase {

    private static final String SELF = "localhost:80"; // MockMvc's own address

    @Autowired private MockMvcTester http;
    @Autowired private JsonMapper json;
    @Autowired private JdbcClient db;

    @Test
    void onlyJsonFromThisHostIsTaken() {
        assertThat(http.post().uri("/reports").header("Host", "rebound.example:8126")
                .contentType(MediaType.APPLICATION_JSON).content(request().toString())).hasStatus(HttpStatus.FORBIDDEN);
        for (MediaType other : List.of(MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED,
                MediaType.APPLICATION_YAML)) { // Spring would read YAML, too
            assertThat(http.post().uri("/reports").header("Host", SELF).contentType(other).content(request().toString()))
                    .as(other.toString()).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            assertThat(http.post().uri("/questions").header("Host", SELF).contentType(other).content("{\"asks\": \"Should we?\"}"))
                    .as(other.toString()).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(http.post().uri("/questions").header("Host", "rebound.example:8126").contentType(MediaType.APPLICATION_JSON)
                .content("{\"asks\": \"Should we?\"}")).hasStatus(HttpStatus.FORBIDDEN);
        for (String unknown : new String[] {"/reports/x", "/reports/999999", "/runs/x", "/pages/999999", "/pages/x", "/pages/99999999999"}) {
            assertThat(http.get().uri(unknown).header("Host", SELF)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(http.get().uri(unknown).header("Host", "rebound.example:8126")).hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(model.received()).isEmpty();
    }

    @Test
    void aListThatCannotBeLookedForIsABadRequestThatSaysWhy() {
        refused(request().put("on", "2031-01-01"), "this web has no pages of that year");
        refused(request().put("since", "2026-12-31"), "since isn't later");
        refused(request().put("asks", " "), "asks: one line");
        refused(request().put("asks", "two\nlines"), "asks: one line");
        refused(request().put("sold", "x".repeat(61)), "sold: one line");
        refused(request().putNull("version"), "version is needed");
        refused(request().without("questions"), "a list of questions is needed");
        refused(listed(), "a list of questions is needed");
        refused(listed(line(), line()), "a question stands twice");
        ObjectNode[] fifty = new ObjectNode[50];
        for (int i = 0; i < 50; i++) {
            fifty[i] = line().put("text", "Do " + i + " lamps last?");
        }
        refused(listed(fifty), "at most 12 questions");
        refused(listed(line().put("text", "x".repeat(5_000))), "1 to 300 characters");
        refused(listed(line().put("text", "Do they?\u202e last")), "one line");
        refused(listed(line().putNull("kind")), "a kind");
        refused(listed(line().put("kind", "PERCENT").put("text", "Do white lights change the number of offences?")), "which way");
        refused(listed(line().put("kind", "PERCENT").put("text", "By how many percent does it change?")), "which way");
        refused(listed(line().without("words")), "1 to 8 words");
        ObjectNode phrase = line();
        phrase.putArray("words").add("speed limit");
        refused(listed(phrase), "one word in small letters");
        refused(request().put("since", "-9999-01-01"), "from the year 1 on"); // Postgres would keep it as -infinity
        ObjectNode empty = request();
        empty.putArray("questions").addNull();
        refused(empty, "a question has a text, a kind and words");

        // What isn't ours, or isn't a text, would get lost without a word.
        refused(request().put("day", "2026-10-12"), "");
        refused(listed(line().put("why", "I'd like to know")), "");
        refused(listed(line().put("kind", 1)), "");
        refused(request().put("version", 0), "");
        refused(request().put("asks", 7), "");
        refused(request().put("sold", 1.5), "");
        refused(listed(line().put("text", 7)), "");
        ObjectNode yes = line();
        yes.putArray("words").add(true);
        refused(listed(yes), "");
        refused(listed(line().put("words", "crime")), "");
        refused(request().toString().replace("\"asks\":", "\"asks\":\"Should we wait?\",\"asks\":"), "");
        refused(request() + "{}", "");
        assertThat(model.received()).isEmpty();
    }

    @Test
    void aReportIsAskedForReadAndItsPagesAndItsRunToo() throws Exception {
        Recorded filmed = Recorded.of("film2-4b", "C3/2");
        model.respondWith(new Replies(filmed));
        ObjectNode line = line().put("text", filmed.question().text());
        line.putArray("words").add("crime").add("offence").add("theft").add("burglar");

        JsonNode started = started(listed(line));
        String report = ended(started);

        assertThat(report).startsWith("Should we buy new lights?\n   1  Is there less crime in streets that have ...")
                .contains(": \"For equal periods there is no fall.\"")
                .containsPattern("since 3 Aug 2026, page [0-9]+: ");
        assertThat(json.readTree(body("/runs/" + started.path("run").asString())).at("/totals/calls").asInt())
                .isEqualTo(filmed.saved().path("calls").asInt());
        int page = db.sql("select max(id) from page where url like '%/p27'").query(Integer.class).single();
        assertThat(body("/pages/" + page)).startsWith("https://ostreyshire-police.example/p27\n3 August 2026, by Ostreyshire Police,"
                + " press office\n 1. Correction: Quarry Lane\n").contains("\n 3. This comparison was wrong.\n");
    }

    @Test
    void oneReportAtATimeAndTheSecondIsToldToWait() throws Exception {
        CountDownLatch mayAnswer = new CountDownLatch(1);
        model.respondWith(request -> {
            await(mayAnswer);
            return ScriptedModel.reply("{}");
        });
        JsonNode first = started(request());
        assertThat(body("/reports/" + first.path("report").asString())).contains("being looked at").endsWith("\nstill working\n");
        assertThat(post(request())).hasStatus(HttpStatus.TOO_MANY_REQUESTS).bodyText().contains("one report at a time");
        mayAnswer.countDown();
        assertThat(ended(first)).contains("READ, AND NO USABLE REPLY: ");
        ended(started(request())); // and then the next
    }

    @Test
    void questionsAreProposedAndNothingIsStored() throws Exception {
        int pages = db.sql("select count(*) from page").query(Integer.class).single();
        int reports = db.sql("select count(*) from report").query(Integer.class).single();
        model.enqueueReply(Recorded.proposals());
        JsonNode proposed = json.readTree(http.post().uri("/questions").header("Host", SELF).contentType(MediaType.APPLICATION_JSON)
                .content("{\"asks\": \"Should Hollinmere replace its old street lights with LED lights?\"}").exchange().getResponse()
                .getContentAsString());
        assertThat(proposed.path("questions")).hasSize(6);
        assertThat(proposed.at("/questions/0").toString()).isEqualTo("{\"heading\":\"money\",\"text\":\"Do LED street lights use less"
                + " electricity than old ones?\",\"kind\":\"YES_NO\",\"words\":[\"electricity\"]}");
        assertThat(db.sql("select count(*) from page").query(Integer.class).single()).isEqualTo(pages);
        assertThat(db.sql("select count(*) from report").query(Integer.class).single()).isEqualTo(reports);

        // The clerk may send the proposals as they came.
        model.respondWith(request -> ScriptedModel.reply("{}"));
        ObjectNode list = request();
        list.set("questions", proposed.path("questions"));
        ended(started(list));

        model.enqueueReply("{");
        assertThat(http.post().uri("/questions").header("Host", SELF).contentType(MediaType.APPLICATION_JSON)
                .content("{\"asks\": \"Should we?\"}")).hasStatus(HttpStatus.BAD_GATEWAY);
        int calls = model.received().size();
        for (String bad : List.of("{}", "{\"asks\": \" \"}", "{\"asks\": \"a\\nb\"}", "{\"asks\": 7}", "{\"asks\": true}",
                "{\"asks\": \"a?\", \"more\": 1}", "{\"asks\": \"a?\", \"asks\": \"b?\"}", "null", "[]", "")) {
            assertThat(post("/questions", bad).getResponse().getStatus()).as(bad).isEqualTo(400);
        }
        assertThat(model.received()).as("and no model was asked").hasSize(calls);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode started(ObjectNode request) throws Exception {
        MvcTestResult answer = post(request);
        assertThat(answer).hasStatus(HttpStatus.ACCEPTED);
        return json.readTree(answer.getResponse().getContentAsString());
    }

    private String ended(JsonNode started) throws Exception {
        for (int i = 0; i < 2_000; i++) {
            String report = body("/reports/" + started.path("report").asString());
            if (!report.endsWith("\nstill working\n")) {
                return report;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("the report doesn't end");
    }

    private String body(String path) throws Exception {
        MvcTestResult answer = http.get().uri(path).header("Host", SELF).exchange();
        assertThat(answer).hasStatusOk();
        return answer.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private void refused(ObjectNode request, String why) {
        refused(request.toString(), why);
    }

    private void refused(String request, String why) {
        MvcTestResult answer = post("/reports", request);
        assertThat(answer.getResponse().getStatus()).as(request).isEqualTo(400);
        assertThat(answer).bodyText().contains(why);
    }

    private MvcTestResult post(ObjectNode request) {
        return post("/reports", request.toString());
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private ObjectNode request() {
        return listed(line());
    }

    private ObjectNode listed(ObjectNode... lines) {
        ObjectNode request = json.createObjectNode().put("asks", "Should we buy new lights?").put("on", "2026-10-12")
                .put("since", "2018-01-01").put("sold", "street lights").put("version", "SOURCES");
        request.putArray("questions").addAll(List.of(lines));
        return request;
    }

    private ObjectNode line() {
        ObjectNode line = json.createObjectNode().put("text", "Do white lights lower the number of offences?")
                .put("kind", "YES_NO");
        line.putArray("words").add("offence").add("crime");
        return line;
    }
}
