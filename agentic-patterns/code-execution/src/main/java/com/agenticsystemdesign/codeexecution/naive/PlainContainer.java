package com.agenticsystemdesign.codeexecution.naive;

import com.agenticsystemdesign.codeexecution.sandbox.Docker;
import com.agenticsystemdesign.codeexecution.sandbox.DockerSandbox;
import java.time.Duration;
import java.util.List;

/**
 * Without the fix: the same container with Docker's own defaults. Only the limits on time, memory, processes
 * and CPU stay, so that your machine is safe, and the program that sends something away gets a network with no
 * way out. It runs the recorded programs in {@code escapes/} and no others.
 */
public final class PlainContainer extends DockerSandbox {

    /** What Docker takes if nobody names a network: the internet, and this machine's own services. */
    static final String DEFAULT_NETWORK = "bridge";

    private final String network;

    /** @param network Docker's default, or one with no way out where a program sends something away */
    PlainContainer(Docker docker, Duration timeLimit, String network) {
        super(docker, timeLimit);
        this.network = network;
    }

    @Override
    protected List<String> walls() {
        return List.of("--network", network);
    }
}
