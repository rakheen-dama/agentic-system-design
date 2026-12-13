package com.agenticsystemdesign.agentsandharnesses.sandbox;

import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Demo only: {@code POST /sandbox/probe} runs the escape probe and returns what each attempt found (~15 s). It
 * exists only when {@code agent.demo-endpoints} is on (demo.sh turns it on; off by default), and only a maintainer
 * may call it: each call starts containers.
 */
@RestController
@ConditionalOnBooleanProperty("agent.demo-endpoints")
public class SandboxProbeController {

    private final SandboxProbe probe;
    private final Identity identity;

    SandboxProbeController(SandboxProbe probe, Identity identity) {
        this.probe = probe;
        this.identity = identity;
    }

    @PostMapping("/sandbox/probe")
    SandboxProbe.Report probe(@RequestHeader(name = Identity.HEADER, required = false) String user) {
        if (!identity.isMaintainer(user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "only a maintainer may run the sandbox probe");
        }
        return probe.run();
    }
}
