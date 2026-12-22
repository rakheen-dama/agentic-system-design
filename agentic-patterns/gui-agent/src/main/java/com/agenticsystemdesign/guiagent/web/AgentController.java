package com.agenticsystemdesign.guiagent.web;

import com.agenticsystemdesign.guiagent.agent.GuiAgent;
import com.agenticsystemdesign.guiagent.agent.TaskReply;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * {@code POST /tasks}: the coordinator's request. {@code POST /cards/{id}}: a person's decision on a card. Both take
 * JSON only, so a page in another browser can't send them without a preflight.
 */
@RestController
class AgentController {

    static final int MAX_REQUEST = 500;

    /** @param checks false runs the side without the pattern; default true */
    record TaskRequest(String request, Boolean checks, Double budgetUsd) { }

    record Decision(Boolean approve) { }

    private final GuiAgent agent;

    AgentController(GuiAgent agent) {
        this.agent = agent;
    }

    @PostMapping(path = "/tasks", consumes = MediaType.APPLICATION_JSON_VALUE)
    TaskReply task(@RequestBody TaskRequest body) {
        if (body.request() == null || body.request().isBlank() || body.request().length() > MAX_REQUEST) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "request must be 1 to " + MAX_REQUEST + " characters");
        }
        try {
            return agent.start(body.request().strip(), body.checks() == null || body.checks(), body.budgetUsd());
        } catch (IllegalArgumentException e) { // a budget that isn't a finite number above zero
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping(path = "/cards/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    TaskReply decide(@PathVariable String id, @RequestBody Decision body) {
        if (body.approve() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "approve must be true or false");
        }
        return agent.decide(id, body.approve()).orElseThrow(() -> new ResponseStatusException(HttpStatus.GONE,
                "card " + id + " has been used, has expired or never existed"));
    }
}
