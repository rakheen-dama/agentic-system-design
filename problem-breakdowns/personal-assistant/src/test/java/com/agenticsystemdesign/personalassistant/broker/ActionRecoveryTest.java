package com.agenticsystemdesign.personalassistant.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.world.Persona;
import com.agenticsystemdesign.personalassistant.world.WorldException;
import com.agenticsystemdesign.personalassistant.world.WorldFaults;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 9, the executor and recovery. The lesson: when a send's response is lost, the action may or may not have
 * happened, and a blind retry can do it twice. Each retry here (played by calling the executor again, as Temporal
 * would) finds the action EXECUTING and asks what the provider can promise: a key it still holds, a read-back it can
 * trust, or neither (then it asks the user).
 */
class ActionRecoveryTest extends AssistantTestSupport {

    @Autowired BrokerActivities executor;
    @Autowired Broker broker;
    @Autowired JsonMapper json;

    @Test
    void anActionWhoseResultWasLostIsNeverDoneTwice() throws Exception {
        Persona maya = newUser();
        BrokerSession session = cellOf(maya).broker();

        // (a) A calendar event for Maya alone: approved by policy. The calendar commits it and the response is lost.
        ActionView event = session.propose(new ActionProposal(maya.userId() + "-2", "call-1", ActionKind.CREATE_EVENT,
                Map.of("title", "Dinner with Rui", "start", "2026-12-18T19:30:00Z", "end", "2026-12-18T21:00:00Z")));
        assertThat(event.status()).isEqualTo(ActionStatus.APPROVED);
        assertThat(event.summary()).isEqualTo("Calendar event 'Dinner with Rui' Fri 2026-12-18 19:30-21:00");
        faults.loseResponseAfterCommit(WorldFaults.Op.CREATE_EVENT, 1);
        assertThatThrownBy(() -> executor.execute(event.actionId())).isInstanceOf(WorldException.class);
        assertThat(session.status(event.actionId()).status()).isEqualTo(ActionStatus.EXECUTING);
        // The retry: the calendar still holds the idempotency key, so it resends with it and gets the first event.
        assertThat(executor.execute(event.actionId()).status()).isEqualTo(ActionStatus.DONE);
        assertThat(world.eventsOf(maya.email())).filteredOn(e -> e.title().equals("Dinner with Rui")).hasSize(1);

        // (b) An email, approved, whose response is lost. The mail API has no key: the retry reads the sent folder
        // back by our Message-ID, finds it, and doesn't send again.
        ActionView email = approved(maya, session.propose(new ActionProposal(maya.userId() + "-2", "call-2",
                ActionKind.SEND_EMAIL, Map.of("to", maya.partnerEmail(), "subject", "Friday", "body", "Dinner at 7:30?"))));
        faults.loseResponseAfterCommit(WorldFaults.Op.SEND_MAIL, 1);
        assertThatThrownBy(() -> executor.execute(email.actionId())).isInstanceOf(WorldException.class);
        ActionView sent = executor.execute(email.actionId());
        assertThat(sent.status()).isEqualTo(ActionStatus.DONE);
        assertThat(sent.resultJson()).contains("recovered");
        assertThat(world.mailFrom(maya.email())).hasSize(1);

        // (c) A booking whose response is lost while "My bookings" is down: no key and no read-back, so it is
        // UNKNOWN (never resent), and the card asks Maya.
        ActionView booking = approved(maya, session.fetch(maya.userId() + "-1", "call-3", new WebRequest("POST",
                "https://trattoria-verde.example/book",
                Map.of("day", "2026-12-18", "time", "19:30", "party", "2", "name", "Maya Chen"))).held());
        faults.loseResponseAfterCommit(WorldFaults.Op.BOOK, 1);
        faults.bookingsPageDown(true);
        assertThatThrownBy(() -> executor.execute(booking.actionId())).isInstanceOf(WorldException.class);
        ActionView unknown = executor.execute(booking.actionId());
        assertThat(unknown.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(unknown.resultJson()).contains("My bookings at trattoria-verde.example can't be read right now");
        assertThat(world.bookingsOf(maya.email())).hasSize(1);
        assertThat(broker.open(maya.userId())).extracting(ActionView::actionId).containsExactly(booking.actionId());

        // Maya checks her confirmation email and says it happened.
        var http = http();
        String body = http.perform(post("/dev/token").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"" + maya.userId() + "\",\"role\":\"USER\"}"))
                .andReturn().getResponse().getContentAsString();
        http.perform(post("/approvals/" + booking.actionId() + "/resolve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + json.readTree(body).get("accessToken").asString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"happened\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"));
        assertThat(executor.execute(booking.actionId()).status()).isEqualTo(ActionStatus.DONE);
        assertThat(world.bookingsOf(maya.email())).hasSize(1);
    }

    private ActionView approved(Persona user, ActionView card) {
        assertThat(card.status()).isEqualTo(ActionStatus.AWAITING_APPROVAL);
        return broker.decide(user.userId(), card.actionId(), true, card.bindingHash());
    }
}
