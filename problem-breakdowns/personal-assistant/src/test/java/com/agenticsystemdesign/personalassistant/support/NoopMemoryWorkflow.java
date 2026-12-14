package com.agenticsystemdesign.personalassistant.support;

import com.agenticsystemdesign.personalassistant.memory.MemoryWorkflow;
import io.temporal.workflow.Workflow;
import java.util.ArrayList;
import java.util.List;

/** A stand-in for WP-C's memory workflow: takes the finished-task signals and does nothing with them. */
public class NoopMemoryWorkflow implements MemoryWorkflow {

    private final List<String> finished = new ArrayList<>();

    @Override
    public void run() {
        Workflow.await(() -> false);
    }

    @Override
    public void taskFinished(String taskId, int run) {
        finished.add(taskId + "#" + run);
    }

    @Override
    public ForgetResult forget(String what) {
        return new ForgetResult(List.of());
    }
}
