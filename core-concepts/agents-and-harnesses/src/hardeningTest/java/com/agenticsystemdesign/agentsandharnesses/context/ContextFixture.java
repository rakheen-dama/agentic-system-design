package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinitions;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The context package on its own: a real Postgres (compose.yaml's image, Flyway's schema), application.yaml's
 * {@code agent.*} values, an in-memory trace and fixed tool definitions. No Spring context, no other package.
 */
final class ContextFixture {

    static final ToolScope SCOPE = new ToolScope(EnumSet.of(ToolName.LIST_FILES, ToolName.READ_FILE,
            ToolName.SEARCH_CODE, ToolName.RUN_TESTS, ToolName.EDIT_FILE, ToolName.FINISH_TASK), "shop/fixes");

    /** Deterministic definitions, as the tools package must produce them. */
    static final ToolDefinitions TOOLS = scope -> scope.tools().stream()
            .map(tool -> new ToolDefinition(tool.wireName(), "Does " + tool.wireName() + " in the workspace.",
                    "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"}}}"))
            .toList();

    private static final PostgreSQLContainer POSTGRES = startPostgres();
    static final JdbcClient JDBC = JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(),
            POSTGRES.getUsername(), POSTGRES.getPassword()));

    private ContextFixture() {
    }

    private static PostgreSQLContainer startPostgres() {
        var postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine"))
                .withDatabaseName("harness").withUsername("harness").withPassword("harness");
        postgres.start();
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load()
                .migrate();
        return postgres;
    }

    static String newRunId() {
        return "run-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** application.yaml's values for what this package reads. */
    static AgentProperties properties() {
        return properties(20);
    }

    static AgentProperties properties(int maxTurns) {
        return new AgentProperties(null, new AgentProperties.ModelSettings("scripted", "scripted", 8192, false), null,
                new AgentProperties.Anthropic("claude-haiku-5-5", 8192, 0.50, 2.00), 0.50, null, null, null, Map.of(),
                new AgentProperties.Limits(maxTurns, Duration.ofMinutes(3), Duration.ofMinutes(4), 3, 5, 3, 1024),
                new AgentProperties.Context(0.6, 3, 0.1, 2, 2400), null, null, null, null, null, null,
                new AgentProperties.Subagent(6, 0.3, 1200), null);
    }

    /** The trace port in memory. */
    static final class FakeTrace implements Trace {

        private final List<TraceEvent> events = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void record(TraceEvent event) {
            events.add(event);
        }

        @Override
        public List<TraceEvent> events(String runId) {
            synchronized (events) {
                return events.stream().filter(e -> e.runId().equals(runId)).toList();
            }
        }
    }

    /** Writes a run record the way the workflow's activities would: the task, then turns with their seqs. */
    static final class RecordWriter {

        private final RunRecord record;
        private final String runId;
        private int seq = 1;
        private int turn = 0;

        RecordWriter(RunRecord record, String runId, String task) {
            this.record = record;
            this.runId = runId;
            record.append(runId, Entry.task(task));
        }

        /** One model turn: text, its calls, and one recorded result per call (in call order). */
        RecordWriter turn(String text, List<ToolCall> calls, List<String> results) {
            turn++;
            record.append(runId, Entry.assistant(seq++, text, calls));
            for (int i = 0; i < results.size(); i++) {
                record.append(runId, Entry.toolResult(seq++, calls.get(i).id(), results.get(i), null));
            }
            return this;
        }

        RecordWriter read(String path, String result) {
            return turn("", List.of(call("read_file", "{\"path\":\"" + path + "\"}")), List.of(result));
        }

        /** {@code count} reads in one turn, each returning {@code chars} characters. */
        RecordWriter parallelReads(int count, int chars) {
            List<ToolCall> calls = new ArrayList<>();
            List<String> results = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                calls.add(new ToolCall("call_" + (turn + 1) + "_" + (i + 1), "read_file",
                        "{\"path\":\"src/shop/File" + i + ".java\"}"));
                results.add(text(chars));
            }
            return turn("", calls, results);
        }

        RecordWriter harness(String note) {
            record.append(runId, Entry.harness(seq++, note));
            return this;
        }

        ToolCall call(String tool, String argumentsJson) {
            return new ToolCall("call_" + (turn + 1) + "_1", tool, argumentsJson);
        }

        /** The seq the next model reply will be recorded at. */
        int nextSeq() {
            return seq;
        }

        int turns() {
            return turn;
        }
    }

    /**
     * Filler of exactly {@code chars} characters, in words, so its raw token count stays near chars / 4 and the
     * fixtures' sizes say where the compaction thresholds fall. (Code counts about twice as high before the first
     * real count calibrates it; {@code aLowEstimateIsCorrectedByTheLastRealCount} shows the calibration.)
     */
    static String text(int chars) {
        var out = new StringBuilder();
        while (out.length() < chars) {
            out.append("the total adds each item price times its count\n");
        }
        return out.substring(0, chars);
    }
}
