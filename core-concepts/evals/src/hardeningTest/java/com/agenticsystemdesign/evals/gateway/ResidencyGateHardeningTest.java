package com.agenticsystemdesign.evals.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * One local model resident under concurrent calls, with two fake local models and no Ollama: calls for the resident
 * model overlap; a call for the other waits for them to finish, and only then unloads the resident one.
 */
class ResidencyGateHardeningTest {

    @Test
    void aCallForAnotherModelWaitsForTheResidentOnesCallsThenUnloadsIt() throws Exception {
        List<String> unloaded = new CopyOnWriteArrayList<>();
        ResidencyGate<String> gate = new ResidencyGate<>(unloaded::add);

        gate.enter("A"); // a call for A is in flight
        AtomicBoolean bEntered = new AtomicBoolean();
        Thread b = Thread.ofPlatform().start(() -> {
            try {
                gate.enter("B");
                bEntered.set(true);
                gate.exit();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        await().atMost(Duration.ofSeconds(5)).until(() -> b.getState() == Thread.State.WAITING);
        assertThat(bEntered).as("B waits while A answers").isFalse();
        assertThat(unloaded).as("A is not unloaded mid-request").isEmpty();

        gate.enter("A"); // a second call for A overlaps the first
        gate.exit();
        assertThat(bEntered).as("one of A's calls is still in flight").isFalse();
        assertThat(unloaded).isEmpty();

        gate.exit(); // A's last call finished
        b.join(Duration.ofSeconds(5));
        assertThat(bEntered).isTrue();
        assertThat(unloaded).as("A unloaded once, after its calls").containsExactly("A");

        gate.enter("B"); // B is resident now: nothing to unload
        gate.exit();
        assertThat(unloaded).containsExactly("A");
    }
}
