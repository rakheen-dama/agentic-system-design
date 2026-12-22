package com.agenticsystemdesign.humanintheloop.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.humanintheloop.support.DevServerDeskTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/**
 * A page in the user's browser can point a name of its own at 127.0.0.1 (DNS rebinding) and send what it likes. Its
 * requests carry that name; a form it posts carries no JSON. Neither may write anything, let alone decide.
 */
class LocalOnlyTest extends DevServerDeskTest {

    @Test
    void aPageFromAnotherSiteCanNeitherWriteNorDecide() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        JsonNode card = card(run, "Refund £192.00", 1);
        int runs = runs();

        assertThat(send(post("/cards/" + card.path("proposalId").asString() + "/decision")
                .header("Host", "evil.example:8110").header("Authorization", "Bearer ana-token")
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1,\"decision\":\"APPROVE\"}"))
                .status()).isEqualTo(403);
        assertThat(send(post("/messages").header("Host", "evil.example")
                .contentType(MediaType.APPLICATION_JSON).content("{\"orderId\":\"BW-3107\",\"message\":\"Hi\"}"))
                .status()).isEqualTo(403);
        assertThat(send(post("/messages").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("orderId=BW-3107&message=Hi")).status()).as("a form, which any page may post").isEqualTo(415);
        assertThat(send(post("/demo/reset").contentType(MediaType.TEXT_PLAIN)).status()).isEqualTo(415);

        assertThat(cards(run)).containsExactly(card);
        assertThat(refunded()).isZero();
        assertThat(runs()).isEqualTo(runs);
        assertThat(send(post("/messages").header("Host", "127.0.0.1:8110").contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderId\":\"BW-3107\",\"message\":\"Hi\"}")).status()).as("its own name").isEqualTo(202);
        decide("ana", card, reject("No."));
    }

    private int runs() {
        return jdbc.sql("select count(*) from runs").query(Integer.class).single();
    }
}
