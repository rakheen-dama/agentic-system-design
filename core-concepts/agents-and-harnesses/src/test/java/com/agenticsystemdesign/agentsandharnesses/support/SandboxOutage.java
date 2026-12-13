package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.contracts.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxJob;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxUnavailableException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The real Docker sandbox, with one fault the tests can switch on: Docker is down, so nothing can run at all. The
 * verifier must then say UNVERIFIED, never VERIFIED. Switch it back off in a {@code finally}: the context is shared.
 */
public class SandboxOutage implements Sandbox {

    private final Sandbox real;
    private final AtomicBoolean down = new AtomicBoolean();

    public SandboxOutage(Sandbox real) {
        this.real = real;
    }

    public void down() {
        down.set(true);
    }

    public void up() {
        down.set(false);
    }

    @Override
    public SandboxResult run(SandboxJob job) {
        if (down.get()) {
            throw new SandboxUnavailableException("Cannot connect to the Docker daemon (injected outage)", null);
        }
        return real.run(job);
    }
}
