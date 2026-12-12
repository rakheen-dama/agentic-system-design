package com.agenticsystemdesign.agentsandharnesses.web;

import com.agenticsystemdesign.agentsandharnesses.suite.TaskSuite;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Runs the task suite synchronously (it takes minutes against a real model). Results also go to build/evals/. */
@RestController
public class SuiteController {

    private final TaskSuite suite;

    public SuiteController(TaskSuite suite) {
        this.suite = suite;
    }

    public record SuiteRequest(List<String> issues, Integer repeats) { }

    @PostMapping("/suite/run")
    public TaskSuite.Report run(@RequestBody SuiteRequest body) {
        List<String> issues = body.issues() == null || body.issues().isEmpty()
                ? List.of("ISSUE-101", "ISSUE-102", "ISSUE-103") : body.issues();
        return suite.run(issues, body.repeats() == null ? 3 : Math.min(5, Math.max(1, body.repeats())));
    }
}
