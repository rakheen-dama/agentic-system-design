package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * C11: the verifier tests a suspected change by running the repository's own reproducer at the change's parent and
 * at the change, each in a throwaway container with no network. The sandbox worker is off in tests; this calls the
 * activity's implementation directly.
 */
class ExperimentTest extends IncidentTestSupport {

    @Autowired SandboxActivitiesImpl activities;
    @Autowired EvidenceStore evidence;

    @Test
    void theExperimentReproducesTheTimeoutInsideTheSandbox() throws Exception {
        assumeTrue(docker("image", "inspect", "eclipse-temurin:25-jdk-alpine") == 0,
                "skipped: needs Docker and the image (docker pull eclipse-temurin:25-jdk-alpine)");
        Instant alertAt = now();
        model.on(Role.LEAD).says("Checkout fails on payments timeouts.");
        String inv = postAlert(startIncident("checkout-timeout"));
        var verifier = new ToolContext(inv, "verifier", AuthorKind.VERIFIER, Realm.live(), alertAt);

        ToolOutcome outcome = activities.run(verifier, new ToolCall("call-1", "run_experiment",
                "{\"change_id\": \"C-311\", \"scenario\": \"payments-latency\"}"));

        // Before C-311 (timeout 2000 ms) payments' 420 ms answer arrives; after it (250 ms) the client gives up.
        assertThat(outcome.status()).isEqualTo(ToolOutcome.Status.OK);
        Evidence saved = evidence.get(inv, outcome.evidenceSeqs().getFirst()).orElseThrow();
        assertThat(saved.headline()).matches("run_experiment C-311 payments-latency: "
                + "before 200 OK in \\d+ ms; after TIMEOUT at \\d+ ms \\(timeout-ms 250\\)");
        assertThat(saved.author()).isEqualTo("verifier");
        assertThat(saved.source()).isEqualTo("sandbox");
        assertThat(saved.queryJson()).contains("\"before\": \"91d03f2\"", "\"after\": \"4be1a7c\"");
        assertThat(outcome.content()).contains("Saved as \"" + saved.ref() + "\"");
        // Both runs tried to reach the real payments service and couldn't: the containers had no network.
        assertThat(saved.body().split("egress: blocked \\(Network unreachable\\)", -1)).hasSize(3);
        // Every container is gone.
        assertThat(dockerOutput("ps", "--all", "--quiet", "--filter", "label=" + DockerSandbox.LABEL + "=" + inv)).isBlank();

        // A scenario the repository doesn't hold: the model is told what exists, and nothing runs.
        ToolOutcome unknown = activities.run(verifier, new ToolCall("call-2", "run_experiment",
                "{\"change_id\": \"C-311\", \"scenario\": \"checkout-load\"}"));
        assertThat(unknown.status()).isEqualTo(ToolOutcome.Status.INVALID);
        assertThat(unknown.content()).contains("Experiments there: [payments-latency]");
        assertThat(evidence.list(inv)).filteredOn(e -> e.tool().equals("run_experiment")).hasSize(1);
    }

    private static int docker(String... args) throws Exception {
        return run(args).exit();
    }

    private static String dockerOutput(String... args) throws Exception {
        return run(args).output();
    }

    private record Ran(int exit, String output) { }

    /** Output to a file (a full pipe never blocks Docker), a bounded wait, the process destroyed if it stalls. */
    private static Ran run(String... args) throws Exception {
        Path out = Files.createTempFile("docker-", ".out");
        try {
            Process p = new ProcessBuilder(command(args)).redirectErrorStream(true).redirectOutput(out.toFile())
                    .start();
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
                return new Ran(-1, Files.readString(out));
            }
            return new Ran(p.exitValue(), Files.readString(out));
        } finally {
            Files.deleteIfExists(out);
        }
    }

    private static String[] command(String... args) {
        String[] command = new String[args.length + 1];
        command[0] = "docker";
        System.arraycopy(args, 0, command, 1, args.length);
        return command;
    }
}
