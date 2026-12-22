package com.agenticsystemdesign.guiagent.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.gateway.ScriptedModel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * The web layer as a page elsewhere would meet it: another host is refused before any controller, a form post can't
 * change anything (JSON only, so a browser needs a CORS preflight that nobody answers), and a used card is 410.
 */
@SpringBootTest(properties = {"agent.model.provider=scripted", "gui.site-port=0"})
@AutoConfigureMockMvc
class WebLayerTest {

    private static final String SELF = "localhost:80"; // MockMvc's own address

    @Autowired
    private MockMvcTester http;
    @Autowired
    private ScriptedModel model;

    @Test
    void onlyJsonFromThisHostChangesAnything() {
        model.reset();
        assertThat(http.post().uri("/cards/abc").header("Host", "rebound.example:8115")
                .contentType(MediaType.APPLICATION_JSON).content("{\"approve\": true}")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(http.get().uri("/demo/round").header("Host", "rebound.example:8115")).hasStatus(HttpStatus.FORBIDDEN);

        for (String path : new String[] {"/tasks", "/cards/abc", "/demo/reset", "/demo/phone-order", "/demo/change-meal",
                "/demo/close-kitchen", "/demo/look"}) {
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .content("approve=true&request=x")).as(path).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(http.post().uri("/cards/abc").header("Host", SELF).contentType(MediaType.APPLICATION_JSON)
                .content("{\"approve\": true}")).hasStatus(HttpStatus.GONE);
        assertThat(http.post().uri("/tasks").header("Host", SELF).contentType(MediaType.APPLICATION_JSON)
                .content("{\"request\": \" \"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(http.post().uri("/demo/reset").header("Host", SELF).contentType(MediaType.APPLICATION_JSON))
                .hasStatusOk();
        assertThat(model.received()).isEmpty();
    }
}
