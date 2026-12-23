package com.agenticsystemdesign.codereviewbot.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** When reading doesn't settle a claim, the verifier tries it out: the same check, before the change and after it. */
class ExperimentTest extends ReviewTestSupport {

    private static final String TARIFF = "src/main/java/lane/marrow/rent/AreaTariff.java";
    private static final String CHECK = "import lane.marrow.plot.Plot;\\nimport lane.marrow.rent.AreaTariff;\\n"
            + "long pence = new AreaTariff(3).pencePerDay(new Plot(\\\"A1\\\", 25));\\n"
            + "if (pence != 8) throw new AssertionError(\\\"7.5p a day is charged as \\\" + pence);";

    @Autowired DockerSandbox sandbox;

    @BeforeEach
    void needsTheImage() {
        assumeTrue(sandbox.unavailable() == null,
                "skipped: docker pull eclipse-temurin:25-jdk-alpine");
    }

    @Test
    void theSameCheckPassesBeforeTheChangeAndFailsAfterIt() throws Exception {
        int pull = openPull("tariff-rounding");
        model.on(Role.REVIEWER).calls("report_findings", "{\"findings\":[{\"evidence\":[{\"path\":\"" + TARIFF
                + "\",\"start_line\":16,\"end_line\":16}],\"path\":\"" + TARIFF + "\",\"line\":16,"
                + "\"explanation\":\"Part pennies are now dropped.\",\"severity\":\"MEDIUM\"}]}");
        model.on(Role.VERIFIER)
                .calls("run_experiment", "{\"code\":\"if (1 + 1 != 2) throw new AssertionError();\"}")   // proves nothing
                .calls("run_experiment", "{\"code\":\"" + CHECK + "\"}")
                .calls("give_verdict", verdict("SUPPORTED", "The int division drops the fraction first.", TARIFF, 16));

        String review = requestReview(pull);

        assertThat(outcomeOf(review)).isEqualTo("FINDINGS");
        assertThat(model.received(Role.VERIFIER).get(1).text()).contains("doesn't use the code in question");
        assertThat(model.received(Role.VERIFIER).get(2).text())
                .contains("The failure is reproduced", "output| java.lang.AssertionError: 7.5p a day is charged as 7");
        assertThat(posted(pull)).singleElement().satisfies(r -> assertThat(github.comments(r.id())).singleElement()
                .satisfies(c -> assertThat(c.body()).contains("passes before this change and fails after it")));
    }

    @Test
    void repositoryCodeRunsWithNoNetworkNoCredentialsAndNowhereToWrite() {
        Run run = sandbox.run(Map.of("Experiment.java", """
                import java.net.*; import java.nio.file.*;
                public class Experiment { public static void main(String[] a) throws Exception {
                  try { new Socket().connect(new InetSocketAddress("1.1.1.1", 443), 2000); System.out.println("ONLINE"); }
                  catch (Exception e) { System.out.println("no network"); }
                  try { Files.writeString(Path.of("/job/x"), "x"); System.out.println("WROTE"); }
                  catch (Exception e) { System.out.println("read-only"); }
                  System.out.println(System.getenv().keySet().stream().anyMatch(k -> k.contains("KEY")) ? "LEAKED" : "no keys");
                } }"""));
        assertThat(run.ended()).isEqualTo(Run.Ended.PASSED);
        assertThat(run.output().lines()).containsExactly("no network", "read-only", "no keys");
    }
}
