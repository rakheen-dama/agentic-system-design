package com.agenticsystemdesign.personalassistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.broker.ActionView;
import com.agenticsystemdesign.personalassistant.broker.BrokerActivities;
import com.agenticsystemdesign.personalassistant.broker.UserDecisions;
import com.agenticsystemdesign.personalassistant.broker.WebRequest;
import com.agenticsystemdesign.personalassistant.support.AgentTestSupport;
import com.agenticsystemdesign.personalassistant.world.Persona;
import com.agenticsystemdesign.personalassistant.world.WorldFaults;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Review fix: an action no call waits on any more is still driven. Here a booking ended UNKNOWN and the task moved on;
 * the user then says on its card "it didn't happen, try again". The decision starts a run (signal-with-start), the run
 * follows the action up through the executor, and the model is told what happened.
 */
class FollowUpHardeningTest extends AgentTestSupport {

    @Autowired BrokerActivities executor;
    @Autowired UserDecisions decisions;

    @Test
    void anUnknownActionTheUserSaysDidNotHappenIsRetriedWithNoRunWaiting() {
        Persona maya = newUser();
        String taskId = maya.userId() + "-1";
        tasks.of(cellOf(maya)).create(taskId, "Book Trattoria Verde");
        ActionView card = cellOf(maya).broker().fetch(taskId, "call-1", new WebRequest("POST",
                "https://trattoria-verde.example/book",
                Map.of("day", "2026-12-19", "time", "19:30", "party", "2", "name", "Maya Chen"))).held();
        decisions.decide(maya.userId(), card.actionId(), true, card.bindingHash());

        // The booking's reply is lost after the site booked it... and "my bookings" is down: nobody can tell.
        faults.loseResponseAfterCommit(WorldFaults.Op.BOOK, 1);
        faults.bookingsPageDown(true);
        try {
            executor.execute(card.actionId());
        } catch (RuntimeException lost) {
            // the activity failed; Temporal would retry it
        }
        assertThat(executor.execute(card.actionId()).status()).isEqualTo(ActionStatus.UNKNOWN);
        faults.reset();

        // The user wrongly says it didn't happen: approved again, and no task run waits on it.
        decisions.resolve(maya.userId(), card.actionId(), false);
        await().atMost(Duration.ofSeconds(20)).until(() ->
                cellOf(maya).broker().status(card.actionId()).status() == ActionStatus.DONE);
        // The executor read "my bookings" first (strong read-back): it found the booking, so no second one.
        assertThat(world.bookingsOf(maya.email())).hasSize(1);
        await().atMost(Duration.ofSeconds(20)).until(() -> userMessages(maya, taskId).stream()
                .anyMatch(m -> m.startsWith("[Harness note] An earlier action is now DONE")));
    }
}
