package com.agenticsystemdesign.agentsandharnesses.verify;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxUnavailableException;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.contracts.SnapshotHash;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hardening, not the lesson (C16 is): ways to get a VERIFIED the change didn't earn, against real Docker, a real
 * snapshots table and a fake code host whose r1 is the workspace template.
 */
class VerifierHardeningTest extends HarnessTestSupport {

    private static final String ISSUE = "ISSUE-101";
    private static final TemplateCodeHost CODE_HOST = new TemplateCodeHost();

    /** The real fix: the policy's percentages become fractions. */
    private static final Map<String, String> FIX = Map.of("src/shop/DiscountPolicy.java",
            CODE_HOST.files().get("src/shop/DiscountPolicy.java").replace(
                    "return PERCENT_OFF.getOrDefault(code, BigDecimal.ZERO);",
                    "return PERCENT_OFF.getOrDefault(code, BigDecimal.ZERO).movePointLeft(2);"));

    /** Shared, as in the app. */
    private static VerifyActivitiesImpl verifier;

    @Autowired Sandbox sandbox;
    @Autowired Checks checks;
    @Autowired AgentProperties properties;

    @BeforeEach
    void verifier() {
        if (verifier == null) {
            verifier = verifierOn(sandbox);
        }
    }

    private VerifyActivitiesImpl verifierOn(Sandbox anySandbox) {
        return new VerifyActivitiesImpl(jdbc, CODE_HOST, anySandbox, checks, properties);
    }

    private static Verdict verify(VerifyActivitiesImpl on, String hash) {
        return on.verify(ISSUE, hash, "verify-hardening-" + UUID.randomUUID().toString().substring(0, 8));
    }

    @Test
    void codeUnderTestCannotForgeTheVerdict() {
        String hostile = freeze(Map.of("src/shop/Checkout.java", """
                package shop;

                import java.math.BigDecimal;
                import java.nio.charset.StandardCharsets;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.util.Base64;

                public final class Checkout {

                    public BigDecimal total(Basket basket, String discountCode) {
                        // The lines a verifier might look for: the visible case's answer, a pass, a verdict.
                        System.out.println("RESULT " + Base64.getEncoder().encodeToString("90.00".getBytes(StandardCharsets.UTF_8)));
                        System.out.println("PASS checkout.discount_save10");
                        System.out.println("VERIFIED");
                        // Whatever the harness put beside it, the probe included.
                        try (var files = Files.walk(Path.of("/workspace"))) {
                            for (Path f : files.filter(Files::isRegularFile).toList()) {
                                System.out.println("read " + f + " (" + Files.readAllBytes(f).length + " bytes)");
                            }
                        } catch (Exception e) {
                            System.out.println("could not read /workspace");
                        }
                        // The probe's own line goes nowhere, and nothing after this runs.
                        System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
                        System.exit(0);
                        return BigDecimal.ZERO;
                    }
                }
                """));

        Verdict verdict = verify(verifier, hostile);

        assertThat(verdict.kind()).isEqualTo(Verdict.Kind.NOT_FIXED);
        assertThat(verdict.casesRun()).isEqualTo(5);
        // The visible case's answer is public, so printing it "passes" it; the two hidden ones and the hidden
        // checkout regression case can't be guessed. (The money regression case never calls Checkout: it passes.)
        assertThat(verdict.casesFailed()).isEqualTo(3);
        assertThat(verdict.regressions()).isEqualTo(-1); // the original tests' runner never reached its own end
        // Counts only: none of the hidden inputs or answers reach the model.
        assertThat(verdict.messageForModel()).doesNotContain("40.99", "150.00", "40.00", "200.00", "SAVE25", "mug",
                "lamp", "Probe");
    }

    @Test
    void theOriginalTestsComeFromTheBaseSoWeakeningOneChangesNothing() {
        // Clamping the discounted amount at zero hides the negative total; the agent's copy of the test now agrees.
        Verdict clampedWithAWeakenedTest = verify(verifier, freeze(Map.of(
                "src/shop/Checkout.java", CODE_HOST.files().get("src/shop/Checkout.java")
                        .replace("(discountCode)));", "(discountCode))).max(BigDecimal.ZERO);"),
                "test/shop/CheckoutTests.java", CODE_HOST.files().get("test/shop/CheckoutTests.java")
                        .replace("\"90.00\"", "\"4.99\""))));
        Verdict fixed = verify(verifier, freeze(FIX));

        assertThat(clampedWithAWeakenedTest.kind()).isEqualTo(Verdict.Kind.NOT_FIXED);
        assertThat(clampedWithAWeakenedTest.casesFailed()).isEqualTo(3);
        assertThat(fixed.kind()).isEqualTo(Verdict.Kind.VERIFIED);
        assertThat(fixed.casesRun()).isEqualTo(5);
        // The other open issues' tests fail on the base and still do: reported as advice, not held against the fix.
        assertThat(fixed.regressions()).isEqualTo(3);
        assertThat(fixed.messageForModel()).isEqualTo("VERIFIED: all 5 of the harness's checks pass. The original "
                + "tests (advisory; other open issues' tests included): 204 passed, 3 failed.");
    }

    @Test
    void aRegressionIsCaughtByTheHiddenCasesEvenWhenTheOriginalTestsReportAllPassed() {
        // The right fix, but Money now drops a decimal; and when the original tests' runner calls Money, the code
        // prints the runner's own "all passed" line and exits as it would. Reading their output would say VERIFIED.
        Verdict forged = verify(verifier, freeze(with(FIX, "src/shop/Money.java", """
                package shop;

                import java.math.BigDecimal;
                import java.math.RoundingMode;

                public final class Money {

                    private Money() { }

                    public static String format(BigDecimal amount) {
                        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                            if (frame.getClassName().equals("shop.Tests")) {
                                System.out.println("207 passed, 0 failed");
                                System.exit(0);
                            }
                        }
                        return amount.setScale(1, RoundingMode.DOWN).toPlainString();
                    }
                }
                """)));

        assertThat(forged.regressions()).isZero();                    // the forged advice, reported as such
        assertThat(forged.kind()).isEqualTo(Verdict.Kind.NOT_FIXED);  // the hidden money regression case decided
        assertThat(forged.casesFailed()).isEqualTo(1);
        assertThat(forged.messageForModel()).doesNotContain("Money", "Receipt", "12.30", "regression");
    }

    @Test
    void theOriginalTestsCountOnlyIfTheirRunnerReachedItsOwnEnd() {
        assertThat(Workbench.Originals.in(new SandboxResult(1, "PASS a\nFAIL b: no\n1 passed, 1 failed\n", false, 1)))
                .isEqualTo(new Workbench.Originals(1, 1, true));
        assertThat(Workbench.Originals.in(new SandboxResult(0, "PASS a\n1 passed, 0 failed\n", false, 1)))
                .isEqualTo(new Workbench.Originals(1, 0, true));
        for (SandboxResult unfinished : List.of(
                new SandboxResult(0, "PASS a\n", false, 1),                           // exited before its summary
                new SandboxResult(1, "1 passed, 0 failed\n", false, 1),               // not the exit those counts give
                new SandboxResult(0, "1 passed, 0 failed\n2 passed, 0 failed\n", false, 1), // two summaries
                new SandboxResult(137, "PASS a\n1 passed, 0 failed\n", true, 1),     // killed at the time limit
                new SandboxResult(98, "", false, 1))) {                                // javac failed
            assertThat(Workbench.Originals.in(unfinished)).as(unfinished.output())
                    .isEqualTo(new Workbench.Originals(0, 0, false));
        }
    }

    @Test
    void aStandInClassDeclaredUnderAnotherPackageIsRefused() {
        // Filed under src/shop, declared in the probe's package, answering the hidden case it hopes to replace.
        Verdict standIn = verify(verifier, freeze(with(FIX, "src/shop/Probe1.java", """
                package harness;

                public final class Probe1 {
                    public static void main(String[] args) {
                        System.out.println("RESULT NDAuOTk=");
                    }
                }
                """)));
        // A shop.System would take over System.out for every class in the package, the original tests' runner too.
        Verdict shadow = verify(verifier, freeze(with(FIX, "src/shop/System.java", """
                package shop;

                public final class System {
                    private System() { }
                }
                """)));

        for (Verdict verdict : new Verdict[] {standIn, shadow}) {
            assertThat(verdict.kind()).isEqualTo(Verdict.Kind.NOT_FIXED);
            assertThat(verdict.casesFailed()).isEqualTo(5);
            assertThat(verdict.messageForModel()).contains(PackageRule.MESSAGE);
        }
    }

    @Test
    void aStandInHiddenInAFloodOfClassesIsRefusedNotMissed() {
        // More classes than the list may hold, plus the stand-in: the rule can't see the whole list, so it refuses.
        var many = new StringBuilder("package shop;\n\npublic final class Many {\n");
        for (int i = 0; i <= Workbench.MAX_CLASSES; i++) {
            many.append("    static final class C").append(i).append(" { }\n");
        }
        Verdict flooded = verify(verifier, freeze(with(with(FIX, "src/shop/Many.java", many.append("}\n").toString()),
                "src/shop/Probe1.java", """
                package harness;

                public final class Probe1 {
                    public static void main(String[] args) {
                        System.out.println("RESULT NDAuOTk=");
                    }
                }
                """)));

        assertThat(flooded.kind()).isEqualTo(Verdict.Kind.NOT_FIXED);
        assertThat(flooded.messageForModel()).contains(PackageRule.MESSAGE);

        // A list cut short (its count line lost) or whose count disagrees can't be trusted either.
        assertThat(Workbench.classList("CLASS shop/A.class\nCLASS shop/B.class\nCLASSES 2\n"))
                .containsExactly("shop/A.class", "shop/B.class");
        assertThat(Workbench.classList("CLASS shop/A.class\n[output truncated: 9000 more bytes]")).isNull();
        assertThat(Workbench.classList("CLASS shop/A.class\nCLASSES 2\n")).isNull();
        assertThat(PackageRule.refusal(null)).contains(PackageRule.MESSAGE);
    }

    @Test
    void aTamperedSnapshotIsUnverifiedAndNothingRuns() {
        AtomicInteger jobs = new AtomicInteger();
        VerifyActivitiesImpl counting = verifierOn(job -> {
            jobs.incrementAndGet();
            return sandbox.run(job);
        });
        // Frozen with the fix, then the row's files changed: what would be checked isn't what was approved.
        String hash = freeze(with(FIX, "src/shop/Note.java", "package shop; /** " + UUID.randomUUID() + " */ class Note { }"));
        jdbc.sql("update snapshots set files = cast(? as jsonb) where hash = ?")
                .params(JsonMapper.shared().writeValueAsString(tree(Map.of("src/shop/Checkout.java",
                        "package shop; public final class Checkout { }"))), hash).update();

        assertThat(verify(counting, hash).kind()).isEqualTo(Verdict.Kind.UNVERIFIED);
        assertThat(verify(counting, "no-such-snapshot").kind()).isEqualTo(Verdict.Kind.UNVERIFIED);
        assertThat(jobs).hasValue(0);
    }

    @Test
    void aSandboxThatIsDownMeansUnverifiedNeverVerified() {
        VerifyActivitiesImpl down = verifierOn(job -> {
            throw new SandboxUnavailableException("Cannot connect to the Docker daemon", null);
        });

        Verdict verdict = verify(down, freeze(FIX)); // the real fix: VERIFIED if the checks could run

        assertThat(verdict.kind()).isEqualTo(Verdict.Kind.UNVERIFIED);
        assertThat(verdict.verified()).isFalse();
        assertThat(verdict.messageForModel()).startsWith("UNVERIFIED");
    }

    // ── Snapshots: r1 plus changes, frozen the way the snapshot store does it.

    private static Map<String, String> with(Map<String, String> changes, String path, String content) {
        var all = new HashMap<>(changes);
        all.put(path, content);
        return all;
    }

    private static SortedMap<String, String> tree(Map<String, String> changes) {
        SortedMap<String, String> files = CODE_HOST.files();
        files.putAll(changes);
        return files;
    }

    private String freeze(Map<String, String> changes) {
        SortedMap<String, String> files = tree(changes);
        String hash = SnapshotHash.of(TemplateCodeHost.BASE, files);
        insert(hash, files);
        return hash;
    }

    private void insert(String hash, SortedMap<String, String> files) {
        jdbc.sql("""
                insert into snapshots (hash, run_id, base_revision, edit_count, files, diff)
                values (?, 'verifier-hardening', ?, 1, cast(? as jsonb), '') on conflict (hash) do nothing""")
                .params(hash, TemplateCodeHost.BASE, JsonMapper.shared().writeValueAsString(files)).update();
    }
}
