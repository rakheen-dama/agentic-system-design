package com.agenticsystemdesign.agentsandharnesses.skeleton;

import com.agenticsystemdesign.agentsandharnesses.contracts.AdmissionActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChangeActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeRevision;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelReply;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RebaseResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxUnavailableException;
import com.agenticsystemdesign.agentsandharnesses.contracts.Snapshot;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinitions;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.contracts.VerifyActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.context.ToolResults;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.temporal.WorkflowRegistrar;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees;
import java.util.Optional;
import io.temporal.failure.ApplicationFailure;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Fallback;

/** A {@code @Fallback} for every port and activity interface; see the package doc. */
@Configuration(proxyBeanMethods = false)
class SkeletonBeans {

    @Bean
    @Fallback
    WorkflowRegistrar stubWorkflows() {
        return worker -> worker.registerWorkflowImplementationTypes(StubAgentRunWorkflow.class,
                StubInvestigateWorkflow.class);
    }

    // ── Activities: the record and admission ones succeed (the stub workflow calls them), the rest fail for good.

    @Bean
    @Fallback
    RecordActivities noRecords() {
        return new RecordActivities() {
            @Override
            public void recordTask(TaskRecord task) {
            }

            @Override
            public void saveOutcome(String runId, TaskSpec spec, RunOutcome outcome) {
            }
        };
    }

    @Bean
    @Fallback
    AdmissionActivities noAdmission() {
        return new AdmissionActivities() {
            @Override
            public void acquireSlot(String requester, String runId) {
            }

            @Override
            public void releaseSlot(String requester, String runId) {
            }
        };
    }

    @Bean
    @Fallback
    ModelActivities noModelActivities() {
        return new ModelActivities() {
            @Override
            public ModelTurn nextTurn(ModelTurnRequest request) {
                throw notBuilt("ModelActivities", "WP2");
            }
        };
    }

    @Bean
    @Fallback
    ToolActivities noToolActivities() {
        return new ToolActivities() {
            @Override
            public ToolOutcome run(ToolRequest request) {
                throw notBuilt("ToolActivities", "WP3");
            }
        };
    }

    @Bean
    @Fallback
    ChangeActivities noChangeActivities() {
        return new ChangeActivities() {
            @Override
            public Snapshot snapshot(String runId, WorkspaceRef workspace) {
                throw notBuilt("ChangeActivities", "WP5");
            }

            @Override
            public void saveProposal(Proposal proposal) {
                throw notBuilt("ChangeActivities", "WP5");
            }

            @Override
            public PublishResult publish(String idempotencyKey, Proposal proposal, String approvedBy) {
                throw notBuilt("ChangeActivities", "WP5");
            }

            @Override
            public RebaseResult rebase(String runId, WorkspaceRef workspace, String newBase) {
                throw notBuilt("ChangeActivities", "WP5");
            }
        };
    }

    @Bean
    @Fallback
    VerifyActivities noVerifier() {
        return new VerifyActivities() {
            @Override
            public Verdict verify(String issueId, String snapshotHash) {
                throw notBuilt("VerifyActivities", "WP4");
            }
        };
    }

    // ── Ports.

    @Bean
    @Fallback
    ModelAdapter noModel() {
        return new ModelAdapter() {
            @Override
            public String provider() {
                return "none";
            }

            @Override
            public String model() {
                return "none";
            }

            @Override
            public int contextWindow() {
                return 8192;
            }

            @Override
            public ModelReply complete(ModelRequest request) {
                throw new ModelCallException(ModelCallException.Kind.BAD_REQUEST, "no model adapter is wired (WP1)");
            }
        };
    }

    @Bean
    @Fallback
    Sandbox noSandbox() {
        return new Sandbox() {
            @Override
            public SandboxResult run(SandboxJob job) {
                throw new SandboxUnavailableException("no sandbox is wired (WP4)", null);
            }
        };
    }

    @Bean
    @Fallback
    CodeHost noCodeHost() {
        return new CodeHost() {
            @Override
            public CodeRevision revision(String id) {
                throw new UnsupportedOperationException("no code host is wired (WP5)");
            }

            @Override
            public String head(String branch) {
                throw new UnsupportedOperationException("no code host is wired (WP5)");
            }

            @Override
            public PublishResult publish(PublishRequest request) {
                throw new UnsupportedOperationException("no code host is wired (WP5)");
            }
        };
    }

    @Bean
    @Fallback
    Trace noTrace() {
        return new Trace() {
            @Override
            public void record(TraceEvent event) {
            }

            @Override
            public List<TraceEvent> events(String runId) {
                return List.of();
            }
        };
    }

    /** Names only, no schemas: enough for a context to start. */
    @Bean
    @Fallback
    ToolDefinitions bareToolDefinitions() {
        return (ToolScope scope) -> scope.tools().stream()
                .map(tool -> new ToolDefinition(tool.wireName(), tool.wireName(), "{\"type\":\"object\"}"))
                .toList();
    }

    // ── Seams between packages (not Temporal contracts): fail if called before their package exists.

    @Bean
    @Fallback
    ModelGateway noGateway() {
        return (request, seq, attempt, maxCostUsd) -> {
            throw new UnsupportedOperationException("no model gateway is wired (WP1)");
        };
    }

    @Bean
    @Fallback
    ToolResults noToolResults() {
        return new ToolResults() {
            @Override
            public String record(String runId, int seq, String callId, String toolName, String result) {
                throw new UnsupportedOperationException("no run record is wired (WP2)");
            }

            @Override
            public Optional<String> artifact(String runId, String artifactId) {
                return Optional.empty();
            }
        };
    }

    @Bean
    @Fallback
    WorkspaceTrees noWorkspaceTrees() {
        return ref -> {
            throw new UnsupportedOperationException("no workspace is wired (WP3)");
        };
    }

    @Bean
    @Fallback
    ToolPolicy noToolPolicy() {
        return (requester, audience) -> {
            throw new UnsupportedOperationException("no tool policy is wired (WP3)");
        };
    }

    private static ApplicationFailure notBuilt(String what, String workPackage) {
        return ApplicationFailure.newNonRetryableFailure(what + " is not built yet (" + workPackage + ")", "NotBuilt");
    }
}
