package com.agenticsystemdesign.agentsandharnesses.web;

import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Who may see or cancel a run: the person who asked for it, or a maintainer. Nobody else, and nobody unnamed. One rule
 * for every {@code /runs/{id}/**} endpoint (the run, its proposal, its context, cancelling it), so no endpoint can
 * forget it. A subagent's id counts as its parent run's ({@link RunIds}).
 *
 * <p>Laptop gap: identity is the {@value Identity#HEADER} header on a loopback-only app, so any local process can
 * claim any name. Production reads a verified OIDC token at the same place.
 */
@Component
public class RunAccess {

    private final Identity identity;

    public RunAccess(Identity identity) {
        this.identity = identity;
    }

    /**
     * @return the caller, if they may access {@code runId}
     * @throws ResponseStatusException 403 for an unknown caller, or one who is neither the run's requester nor a
     *                                 maintainer
     */
    public Requester check(String user, String runId) {
        Requester caller = identity.resolve(user).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.FORBIDDEN, "unknown caller: send " + Identity.HEADER + " with a known name"));
        if (caller.role() != Role.MAINTAINER && !RunIds.requesterOf(runId).equals(caller.name())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, caller.name() + " may not access " + runId);
        }
        return caller;
    }
}
