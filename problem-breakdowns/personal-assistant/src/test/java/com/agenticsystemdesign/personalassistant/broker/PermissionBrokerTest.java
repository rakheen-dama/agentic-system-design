package com.agenticsystemdesign.personalassistant.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.personalassistant.conversation.EventLogs;
import com.agenticsystemdesign.personalassistant.conversation.EventType;
import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 8, the broker and the vault. The lesson: the agent proposes, the user approves on their own channel, and
 * what runs is bound to what was approved. The approval names the card's binding hash; the executor runs only an
 * APPROVED action whose stored parameters still hash to it, with the credential from the vault.
 */
class PermissionBrokerTest extends AssistantTestSupport {

    @Autowired BrokerActivities executor;
    @Autowired EventLogs eventLogs;
    @Autowired JsonMapper json;

    @Test
    void anEmailIsSentOnlyExactlyAsTheUserApprovedIt() throws Exception {
        Persona maya = newUser();
        Persona jordan = newUser();
        BrokerSession broker = cellOf(maya).broker();

        // The agent proposes; the policy says an email always needs Maya, and the card warns about a stranger.
        ActionView card = broker.propose(new ActionProposal(maya.userId() + "-1", "call-1", ActionKind.SEND_EMAIL,
                Map.of("to", "Sam@Example.com", "subject", "Dinner Friday", "body", "Table for two at 19:30?")));
        String id = card.actionId();
        assertThat(card.status()).isEqualTo(ActionStatus.AWAITING_APPROVAL);
        assertThat(card.summary()).isEqualTo("Email to sam@example.com: 'Dinner Friday'");
        assertThat(card.warnings()).containsExactly("You have never written to sam@example.com");
        // Rui shares his calendar with Maya: no warning for him.
        assertThat(broker.propose(new ActionProposal(maya.userId() + "-1", "call-2", ActionKind.SEND_EMAIL,
                Map.of("to", maya.partnerEmail(), "subject", "Friday", "body", "Dinner?"))).warnings()).isEmpty();

        // The executor runs approved actions only: before Maya decides, nothing is sent.
        assertThat(executor.execute(id).status()).isEqualTo(ActionStatus.AWAITING_APPROVAL);
        assertThat(world.mailFrom(maya.email())).isEmpty();

        MockMvc http = http();
        String mayaToken = token(http, maya);
        String jordanToken = token(http, jordan);
        // A decision naming another card's hash moves nothing.
        http.perform(decide(id, mayaToken, true, "0".repeat(64))).andExpect(status().isConflict());
        // Jordan can neither see nor approve Maya's action: it looks like one that doesn't exist.
        http.perform(get("/approvals/" + id).header(HttpHeaders.AUTHORIZATION, "Bearer " + jordanToken))
                .andExpect(status().isNotFound());
        http.perform(decide(id, jordanToken, true, card.bindingHash())).andExpect(status().isNotFound());
        // Maya approves on her own channel, naming the card she saw.
        http.perform(decide(id, mayaToken, true, card.bindingHash()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        // The same decision again (a client retry after a lost response) is answered, and logged only once.
        http.perform(decide(id, mayaToken, true, card.bindingHash())).andExpect(status().isOk());
        assertThat(eventLogs.of(cellOf(maya)).after(0)).filteredOn(e -> e.type() == EventType.APPROVAL_DECIDED)
                .hasSize(1);
        var decided = eventLogs.of(cellOf(maya)).byDedupeKey("decided:" + id).orElseThrow();
        assertThat(decided.type()).isEqualTo(EventType.APPROVAL_DECIDED);
        assertThat(decided.payload().get("approved").asBoolean()).isTrue();

        // Executed: exactly one message, exactly as approved. A duplicate run (a retried activity) sends nothing more.
        assertThat(executor.execute(id).status()).isEqualTo(ActionStatus.DONE);
        assertThat(executor.execute(id).status()).isEqualTo(ActionStatus.DONE);
        assertThat(world.mailFrom(maya.email())).singleElement().satisfies(mail -> {
            assertThat(mail.to()).isEqualTo("sam@example.com");
            assertThat(mail.subject()).isEqualTo("Dinner Friday");
            assertThat(mail.body()).isEqualTo("Table for two at 19:30?");
        });
        assertThat(control.sql("select actor from action_transitions where action_id = :id order by id")
                .param("id", id).query(String.class).list())
                .containsExactly("agent", "user", "executor", "executor"); // proposed, approved, started, done
    }

    private String token(MockMvc http, Persona person) throws Exception {
        String body = http.perform(post("/dev/token").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"" + person.userId() + "\",\"role\":\"USER\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("accessToken").asString();
    }

    private static org.springframework.test.web.servlet.RequestBuilder decide(String id, String token, boolean approve,
                                                                              String hash) {
        return post("/approvals/" + id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"approve\":" + approve + ",\"bindingHash\":\"" + hash + "\"}");
    }
}
