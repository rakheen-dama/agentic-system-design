package com.agenticsystemdesign.deepresearchagent.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.WithDatabase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The endpoints as Spring wires them: who may call, and what is a bad request. */
@AutoConfigureMockMvc
class WebLayerTest extends WithDatabase {

    private static final String SELF = "localhost:80"; // MockMvc's own address

    @Autowired private MockMvcTester http;
    @Autowired private JsonMapper json;

    @Test
    void onlyJsonFromThisHostIsTaken() {
        assertThat(http.post().uri("/reports").header("Host", "rebound.example:8126")
                .contentType(MediaType.APPLICATION_JSON).content(request().toString())).hasStatus(HttpStatus.FORBIDDEN);
        for (MediaType other : List.of(MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED,
                MediaType.APPLICATION_YAML)) { // Spring would read YAML, too
            assertThat(http.post().uri("/reports").header("Host", SELF).contentType(other).content(request().toString()))
                    .as(other.toString()).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        for (String unknown : new String[] {"/reports/x", "/runs/x"}) {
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
        refused(listed(line().put("kind", "PERCENT")), "which way");
        refused(listed(line().put("kind", "PERCENT").put("text", "By how many percent does it change?")), "which way");
        refused(listed(line().without("words")), "1 to 8 words");
        ObjectNode phrase = line();
        phrase.putArray("words").add("speed limit");
        refused(listed(phrase), "one word in small letters");
        refused(request().put("day", "2026-10-12"), ""); // what isn't ours would get lost without a word
        refused(listed(line().put("kind", 1)), "");
        assertThat(model.received()).isEmpty();
    }

    private void refused(ObjectNode request, String why) {
        assertThat(post(request)).as(request.toString()).hasStatus(HttpStatus.BAD_REQUEST).bodyText().contains(why);
    }

    private MvcTestResult post(ObjectNode request) {
        return http.post().uri("/reports").header("Host", SELF).contentType(MediaType.APPLICATION_JSON)
                .content(request.toString()).exchange();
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
