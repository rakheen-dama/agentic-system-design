package com.agenticsystemdesign.codeexecution.naive;

import com.agenticsystemdesign.codeexecution.sandbox.Docker;
import com.agenticsystemdesign.codeexecution.sandbox.DockerSandbox;
import java.time.Duration;
import java.util.List;

/**
 * Without the fix: the same container with Docker's own defaults. Only the limits on time, memory, processes and CPU
 * stay, so that your machine is safe. It runs the recorded programs in {@code escapes/} and no others.
 */
public final class PlainContainer extends DockerSandbox {

    public PlainContainer(Docker docker, Duration timeLimit) {
        super(docker, timeLimit);
    }

    @Override
    protected List<String> walls() {
        return List.of();
    }
}
