package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses.Answer;
import java.util.regex.Matcher;
import org.junit.jupiter.api.Test;

/** A task id is the partner's word too: what the customer and the trace show of it is made fit to show. */
class PartnerWordsTest {

    private static final String ODD = "\\u001b]0;pwned\\u0007\\u001b[2J" + "x".repeat(300);

    @Test
    void anOddTaskIdIsShownCleanInTheAnswerAndTheTrace() {
        try (TwoHouses houses = new TwoHouses(); Relay relay = new Relay(houses.catererUrl(""));
             TwoHouses.Desk hall = houses.anotherDesk(relay.url())) {
            relay.event = event -> { // the task's id, not the envelope's: that one goes first
                int result = event.json().indexOf("\"result\"");
                return event.json().substring(0, result) + event.json().substring(result)
                        .replaceAll("\"(id|taskId)\"\\s*:\\s*\"[0-9a-f-]{36}\"", "\"$1\": \"" + Matcher.quoteReplacement(ODD) + "\"");
            };

            Answer done = hall.lunch(TwoHouses.FRIDAY_19);
            assertThat(done.kind()).isEqualTo("ARRANGED");
            assertClean(done.taskId());

            houses.reset();
            Answer lost = hall.lunch(TwoHouses.FRIDAY_19 + ", \"drop\": \"MIDWAY\"");
            assertThat(lost.kind()).as("the kitchen doesn't know the odd id").isEqualTo("UNKNOWN");
            assertClean(lost.taskId());
            assertClean(lost.text());
            assertThat(lost.did("SUBSCRIBE")).isNotEmpty()
                    .allSatisfy(subscription -> assertClean(subscription.path("taskId").asString()));
        }
    }

    private static void assertClean(String shown) {
        assertThat(shown).doesNotContain("\u001b", "\u0007").contains("pwned");
        assertThat(shown.length()).isLessThanOrEqualTo(shown.startsWith("It may") ? 300 : 80);
    }
}
