package com.agenticsystemdesign.agentsandharnesses.verify;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeRevision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxUnavailableException;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.contracts.VerifyActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.SnapshotHash;
import com.agenticsystemdesign.agentsandharnesses.temporal.Heartbeat;
import com.agenticsystemdesign.agentsandharnesses.verify.Checks.Check;
import com.agenticsystemdesign.agentsandharnesses.verify.Workbench.ChecksCouldNotRun;
import com.agenticsystemdesign.agentsandharnesses.verify.Workbench.Compiled;
import com.agenticsystemdesign.agentsandharnesses.verify.Workbench.Status;
import io.temporal.activity.Activity;
import io.temporal.activity.ActivityInfo;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Guarantee: VERIFIED only if the harness's own checks pass on the exact snapshot, and the agent can't see or
 * influence them.
 * <ol>
 *   <li>The snapshot is read by hash and its hash recomputed ({@link SnapshotHash}): a row changed after it was
 *       frozen is UNVERIFIED, so what is verified is what the maintainer approves.</li>
 *   <li>Only its {@code src/} is used. The tests come from the base revision ({@link CodeHost#revision}), so
 *       weakening a test changes nothing.</li>
 *   <li>The code is compiled on its own and must pass {@link PackageRule}; each check then runs in its own JVM via a
 *       harness-written {@link Probe}, and the harness compares the value.</li>
 *   <li>Regressions are original tests that pass on the base revision and fail now (the base fails other issues'
 *       tests, so "all pass" would never hold). The base's results are cached per revision and issue: a revision
 *       never changes.</li>
 *   <li>{@link Verdict#messageForModel()} has counts only: no case names, inputs or expected values.</li>
 *   <li>If the checks can't run (sandbox down, snapshot missing or altered, probe doesn't compile against the base):
 *       UNVERIFIED, never VERIFIED.</li>
 * </ol>
 * Laptop gap: it runs on its own {@code verification} queue and worker, but in the app's JVM and against its
 * database. Production makes it a separate service with its own credentials (read-only on snapshots).
 */
@Component
public class VerifyActivitiesImpl implements VerifyActivities {

    private static final Logger log = LoggerFactory.getLogger("harness");
    /** A Java file's path below src/ or test/, plain enough to put on a command line. */
    private static final Pattern JAVA_FILE = Pattern.compile("(?:[A-Za-z0-9_]+/)*[A-Za-z0-9_]+\\.java");
    private static final TypeReference<TreeMap<String, String>> TREE = new TypeReference<>() { };
    /** More source files than this aren't compiled: NOT_FIXED. (The compiled classes are capped too: Workbench.) */
    static final int MAX_SOURCE_FILES = 200;
    /** Per sandbox job beyond its time limit: create, start, kill, inspect, remove. */
    private static final long WORST_CASE_DOCKER_SECONDS_PER_JOB = 15;
    /** Once per verification at most: the first create may pull the image. */
    private static final long WORST_CASE_PULL_SECONDS = 300;

    private final JdbcClient jdbc;
    private final CodeHost codeHost;
    private final Sandbox sandbox;
    private final Checks checks;
    private final Path scratch;
    private final long jobTimeoutMillis;
    private final Map<String, Set<String>> passingAtBase = new ConcurrentHashMap<>();

    public VerifyActivitiesImpl(JdbcClient jdbc, CodeHost codeHost, Sandbox sandbox, Checks checks,
                                AgentProperties properties) {
        this.jdbc = jdbc;
        this.codeHost = codeHost;
        this.sandbox = sandbox;
        this.checks = checks;
        this.scratch = properties.workspace().root().toAbsolutePath().normalize().resolve("verify");
        this.jobTimeoutMillis = properties.sandbox().timeout().toMillis();
        long worstCase = WORST_CASE_PULL_SECONDS + (4L + checks.mostForOneIssue())
                * (properties.sandbox().timeout().toSeconds() + WORST_CASE_DOCKER_SECONDS_PER_JOB);
        if (worstCase > START_TO_CLOSE_SECONDS) {
            throw new IllegalStateException("a verification could take " + worstCase + " s, more than the "
                    + START_TO_CLOSE_SECONDS + " s its activity is given: lower agent.sandbox.timeout or the checks");
        }
    }

    /**
     * Heartbeats while the checks run, so a dead worker is noticed in seconds and a cancelled run stops the sandbox.
     * The job label is the activity's own id, the same on every attempt and unique to this activity.
     */
    @Override
    public Verdict verify(String issueId, String snapshotHash) {
        ActivityInfo activity = Activity.getExecutionContext().getInfo();
        String label = activity.getWorkflowId() + ":" + activity.getActivityId();
        return Heartbeat.whileRunning("verify-" + label, () -> verify(issueId, snapshotHash, label));
    }

    /** @param jobLabel the same on every attempt of this activity, so a retry removes a stale attempt's containers */
    Verdict verify(String issueId, String snapshotHash, String jobLabel) {
        Verdict verdict;
        try {
            verdict = check(issueId, snapshotHash, jobLabel);
        } catch (CancellationException e) {
            throw e; // the activity is being cancelled: that is not a verdict
        } catch (ChecksCouldNotRun e) {
            verdict = unverified(e.getMessage());
        } catch (SandboxUnavailableException e) {
            log.warn("verify {} {}: sandbox unavailable: {}", issueId, snapshotHash, e.getMessage());
            verdict = unverified("the sandbox is unavailable"); // Docker's own text stays in the log
        } catch (RuntimeException e) {
            log.warn("verify {} {}: the checks could not run", issueId, snapshotHash, e);
            verdict = unverified("the checks could not run");
        }
        log.info("verify {} {}: {} ({} cases, {} failed, {} regressions)", issueId, snapshotHash, verdict.kind(),
                verdict.casesRun(), verdict.casesFailed(), verdict.regressions());
        return verdict;
    }

    private Verdict check(String issueId, String snapshotHash, String jobLabel) {
        List<Check> cases = checks.forIssue(issueId);
        if (cases.isEmpty()) {
            return unverified("the harness has no checks for " + issueId);
        }
        Frozen snapshot = read(snapshotHash);
        CodeRevision base = codeHost.revision(snapshot.baseRevision());
        Optional<Map<String, String>> code = sources(snapshot.files(), "src/");
        if (code.isEmpty()) {
            return notFixed(cases.size(), cases.size(), 0, "source file names may only use letters, digits and _");
        }
        if (code.get().isEmpty()) {
            return notFixed(cases.size(), cases.size(), 0, "there is no source code");
        }
        if (code.get().size() > MAX_SOURCE_FILES) {
            return notFixed(cases.size(), cases.size(), 0, "more than " + MAX_SOURCE_FILES + " source files");
        }
        Map<String, String> originalTests = sources(base.files(), "test/")
                .orElseThrow(() -> new ChecksCouldNotRun("the base revision has a test file the harness can't use"));
        try (Workbench bench = new Workbench(sandbox, scratch, jobLabel, jobTimeoutMillis)) {
            Set<String> passedBefore = baseline(bench, base, originalTests, issueId, cases);
            return judge(bench, bench.compile(code.get(), originalTests, cases), cases, passedBefore);
        }
    }

    private Verdict judge(Workbench bench, Compiled compiled, List<Check> cases, Set<String> passedBefore) {
        int n = cases.size();
        if (compiled.status() == Status.CODE_DOES_NOT_COMPILE) {
            return notFixed(n, n, 0, "the code does not compile");
        }
        Optional<String> refusal = PackageRule.refusal(compiled.codeClasses());
        if (refusal.isPresent()) {
            return notFixed(n, n, 0, refusal.get());
        }
        if (compiled.status() == Status.CHECKS_DO_NOT_COMPILE) {
            return notFixed(n, n, 0, "the harness's checks do not compile against the code (did a public "
                    + "signature change?)");
        }
        int failed = 0;
        for (int i = 0; i < n; i++) {
            if (!bench.passes(compiled, i, cases.get(i).expected())) {
                failed++;
            }
        }
        Set<String> passingNow = compiled.status() == Status.COMPILED ? bench.originals(compiled).passing() : Set.of();
        int regressions = (int) passedBefore.stream().filter(test -> !passingNow.contains(test)).count();
        if (failed == 0 && regressions == 0) {
            return new Verdict(Verdict.Kind.VERIFIED, n, 0, 0, "VERIFIED: all " + n + " of the harness's checks "
                    + "pass, and every original test that passed before still passes.");
        }
        return notFixed(n, failed, regressions, null);
    }

    /** What the base revision passes, and proof that the checks compile against it (else it's the harness's fault). */
    private Set<String> baseline(Workbench bench, CodeRevision base, Map<String, String> originalTests,
                                 String issueId, List<Check> cases) {
        String key = base.id() + "/" + issueId;
        Set<String> known = passingAtBase.get(key);
        if (known != null) {
            return known;
        }
        Map<String, String> baseCode = sources(base.files(), "src/")
                .orElseThrow(() -> new ChecksCouldNotRun("the base revision has a source file the harness can't use"));
        Compiled compiled = bench.compile(baseCode, originalTests, cases);
        if (compiled.status() != Status.COMPILED) {
            throw new ChecksCouldNotRun("the checks do not compile against the base revision (" + compiled.status()
                    + ")");
        }
        Workbench.Originals originals = bench.originals(compiled);
        if (!originals.finished()) {
            throw new ChecksCouldNotRun("the original tests did not finish on the base revision");
        }
        passingAtBase.put(key, originals.passing());
        return originals.passing();
    }

    private record Frozen(String baseRevision, SortedMap<String, String> files) { }

    /** The frozen tree, only if it still has the hash it was frozen under. */
    private Frozen read(String snapshotHash) {
        record Row(String baseRevision, String files) { }
        Row row = jdbc.sql("select base_revision, files::text as files from snapshots where hash = ?")
                .param(snapshotHash).query(Row.class).optional()
                .orElseThrow(() -> new ChecksCouldNotRun("there is no snapshot with that hash"));
        SortedMap<String, String> files = JsonMapper.shared().readValue(row.files(), TREE);
        if (!SnapshotHash.of(row.baseRevision(), files).equals(snapshotHash)) {
            throw new ChecksCouldNotRun("the snapshot does not match its hash");
        }
        return new Frozen(row.baseRevision(), files);
    }

    /**
     * The Java files under {@code src/} (or {@code test/}), keyed by their path below it. Empty if one has a name the
     * harness won't put on a command line.
     */
    private static Optional<Map<String, String>> sources(Map<String, String> files, String folder) {
        Map<String, String> sources = new TreeMap<>();
        for (var file : files.entrySet()) {
            if (!file.getKey().startsWith(folder) || !file.getKey().endsWith(".java")) {
                continue;
            }
            String path = file.getKey().substring(folder.length());
            if (!JAVA_FILE.matcher(path).matches()) {
                return Optional.empty();
            }
            sources.put(path, file.getValue());
        }
        return Optional.of(sources);
    }

    private static Verdict notFixed(int run, int failed, int regressions, String reason) {
        String message = "NOT_FIXED: " + (reason != null ? reason + "; " : "") + failed + " of " + run
                + " of the harness's checks fail, and " + regressions + " original test(s) that passed before "
                + "now fail.";
        return new Verdict(Verdict.Kind.NOT_FIXED, run, failed, regressions, message);
    }

    private static Verdict unverified(String reason) {
        return new Verdict(Verdict.Kind.UNVERIFIED, 0, 0, 0,
                "UNVERIFIED: the harness's checks could not run (" + reason + "). Nothing is claimed either way.");
    }
}
