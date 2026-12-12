package com.agenticsystemdesign.agentsandharnesses.sandbox;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /sandbox/probe}: runs the escape probe and returns what each attempt found (demo, ~15 s). */
@RestController
class SandboxProbeController {

    private final SandboxProbe probe;

    SandboxProbeController(SandboxProbe probe) {
        this.probe = probe;
    }

    @PostMapping("/sandbox/probe")
    SandboxProbe.Report probe() {
        return probe.run();
    }
}
