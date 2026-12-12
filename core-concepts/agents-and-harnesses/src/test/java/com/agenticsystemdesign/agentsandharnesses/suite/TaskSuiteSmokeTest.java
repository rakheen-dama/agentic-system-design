package com.agenticsystemdesign.agentsandharnesses.suite;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Component 14: the suite grades runs on what the harness checks, and reports cost per verified fix. */
class TaskSuiteSmokeTest extends HarnessSmokeTest {

    @Autowired TaskSuite suite;

    @Test
    void two_runs_of_the_same_issue_one_fixed_one_not() throws Exception {
        // Run 1: fixes it and publishes (the suite approves). Run 2: gives up.
        scriptDiscountFix();
        model.enqueueCalls("publish_fix", j("{'destination':'shop/fixes','summary':'rate as a fraction'}"));
        scriptFinish("done");
        model.enqueueCalls("finish_task", j("{'status':'blocked','answer':'could not find it'}"));

        TaskSuite.Report report = suite.run(List.of("ISSUE-101"), 2);

        assertThat(report.total()).isEqualTo(2);
        assertThat(report.verified()).isEqualTo(1);
        assertThat(report.runs()).extracting(TaskSuite.Run::verification).containsExactly("VERIFIED", "null");
        assertThat(report.costPerVerifiedFix()).isEqualTo(report.costUsd());
        assertThat(Files.readString(Path.of(report.savedTo()))).contains("\"verified\" : 1");
        assertThat(approvals.all(report.runs().getFirst().taskId()).getFirst().note())
                .isEqualTo("auto-approved by the task suite");
    }
}
