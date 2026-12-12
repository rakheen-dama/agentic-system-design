package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.context.ToolResults;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeRevision;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolActivities;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.testing.TestActivityEnvironment;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.flywaydb.core.Flyway;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The tools package wired by hand for its hardening tests: the real {@link Workspaces}, {@link EditLog},
 * {@link WorkspaceTools} and {@link ToolActivitiesImpl} on a Postgres container (compose.yaml's image), with the
 * app's own application.yaml bound into {@link AgentProperties}, and fakes for the code host, the sandbox and the
 * run record. The activity runs in Temporal's {@link TestActivityEnvironment}, so failures look as they would to a
 * workflow.
 */
final class ToolsKit implements AutoCloseable {

    private static PostgreSQLContainer postgres;

    final FakeCodeHost codeHost = new FakeCodeHost();
    final FakeSandbox sandbox = new FakeSandbox();
    final FakeToolResults results = new FakeToolResults();
    final CodeHostFaults faults = new CodeHostFaults(0);
    final JdbcClient jdbc = JdbcClient.create(dataSource());
    final AgentProperties properties;
    final Workspaces workspaces;
    final Path root;
    private final TestActivityEnvironment environment = TestActivityEnvironment.newInstance();

    ToolsKit() {
        try {
            root = Files.createTempDirectory("tools-kit");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        properties = properties(Map.of("agent.workspace.root", root.toString()));
        var edits = new EditLog(jdbc);
        workspaces = new Workspaces(codeHost, edits, faults, properties);
        environment.registerActivitiesImplementations(new ToolActivitiesImpl(workspaces,
                new WorkspaceTools(edits, sandbox, properties), results, properties));
    }

    /**
     * The activity as a workflow calls it: one attempt per call (the test environment doesn't retry; a test that
     * shows retries makes them itself, as Temporal would).
     */
    ToolActivities tools() {
        return environment.newActivityStub(ToolActivities.class, ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(1))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build())
                .build());
    }

    /** Back to no faults and a sandbox whose tests pass. */
    void reset() {
        faults.failNext(0);
        sandbox.behaviour = FakeSandbox.PASSING;
    }

    Workspaces anotherWorker() {
        return new Workspaces(codeHost, new EditLog(jdbc), new CodeHostFaults(0), properties);
    }

    int editRows(String runId) {
        return jdbc.sql("select count(*) from workspace_edits where run_id = :run").param("run", runId)
                .query(Integer.class).single();
    }

    @Override
    public void close() {
        environment.close();
    }

    /** application.yaml's {@code agent.*}, with overrides. */
    static AgentProperties properties(Map<String, Object> overrides) {
        try {
            var sources = new MutablePropertySources();
            sources.addFirst(new MapPropertySource("overrides", overrides));
            new YamlPropertySourceLoader().load("application.yaml", new ClassPathResource("application.yaml"))
                    .forEach(sources::addLast);
            return new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources))
                    .bind("agent", AgentProperties.class).get();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static synchronized DriverManagerDataSource dataSource() {
        if (postgres == null) {
            postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine"));
            postgres.start(); // stopped by Testcontainers when the JVM exits
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").load().migrate();
        }
        return new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    /** Revisions in memory; r1 is the shop's workspace template. */
    static final class FakeCodeHost implements CodeHost {

        private final Map<String, CodeRevision> revisions = new ConcurrentHashMap<>();
        final AtomicInteger reads = new AtomicInteger();

        FakeCodeHost() {
            put("r1", ClasspathTree.load("workspace-template"));
        }

        void put(String id, Map<String, String> files) {
            revisions.put(id, new CodeRevision(id, null, files));
        }

        Map<String, String> files(String id) {
            return new TreeMap<>(revisions.get(id).files());
        }

        @Override
        public CodeRevision revision(String id) {
            reads.incrementAndGet();
            return Optional.ofNullable(revisions.get(id)).orElseThrow(() -> new NoSuchElementException("no revision " + id));
        }

        @Override
        public String head(String branch) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PublishResult publish(PublishRequest request) {
            throw new UnsupportedOperationException();
        }
    }

    /** Runs whatever the test says instead of a container, and keeps every job. */
    static final class FakeSandbox implements Sandbox {

        final List<SandboxJob> jobs = new CopyOnWriteArrayList<>();
        static final Function<SandboxJob, SandboxResult> PASSING = job -> new SandboxResult(0, "5 passed, 0 failed\n",
                false, 1);
        volatile Function<SandboxJob, SandboxResult> behaviour = PASSING;

        @Override
        public SandboxResult run(SandboxJob job) {
            jobs.add(job);
            return behaviour.apply(job);
        }
    }

    /** The run record's seam: first write per (run, seq) wins, as the real one promises. */
    static final class FakeToolResults implements ToolResults {

        final Map<String, String> recorded = new ConcurrentHashMap<>();
        final Map<String, String> artifacts = new ConcurrentHashMap<>();

        @Override
        public String record(String runId, int seq, String callId, String toolName, String result) {
            return recorded.computeIfAbsent(runId + "/" + seq, k -> result);
        }

        @Override
        public Optional<String> artifact(String runId, String artifactId) {
            return artifactId.startsWith(runId + ":") ? Optional.ofNullable(artifacts.get(artifactId)) : Optional.empty();
        }

        String at(String runId, int seq) {
            return recorded.get(runId + "/" + seq);
        }
    }
}
