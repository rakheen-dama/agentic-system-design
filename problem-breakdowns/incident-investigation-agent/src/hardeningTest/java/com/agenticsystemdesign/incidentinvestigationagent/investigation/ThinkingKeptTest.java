package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A saved turn comes back with Claude's own form of it, or the next step would lose its thinking. */
class ThinkingKeptTest extends IncidentTestSupport {

    @Autowired InvestigationRecords records;

    @Test
    void aTurnIsReadBackWithItsSignedThinking() throws Exception {
        String inv = postAlert(startIncident("checkout-timeout"));
        awaitStatus(inv, InvestigationStatus.REPORTED);
        var replay = new Message.Replay("anthropic", "[{\"signature\":\"s\"}]", "prefix", 12);
        records.appendOnce(inv, "thinker", "k", List.of(new Turn(0, Message.Kind.ASSISTANT, null, "Hm.", null, null,
                null, null, null, replay)));
        assertThat(records.turns(inv, "thinker")).singleElement()
                .satisfies(t -> assertThat(t.message().replay()).isEqualTo(replay));
        assertThat(records.turns(inv, "lead")).allSatisfy(t -> assertThat(t.replay()).isNull());   // none to keep
    }
}
