package com.agenticsystemdesign.parallelization.web;

import com.agenticsystemdesign.parallelization.demo.FaultInjectingModel;
import com.agenticsystemdesign.parallelization.demo.FaultInjectingModel.Fault;
import com.agenticsystemdesign.parallelization.demo.HangingServer;
import com.agenticsystemdesign.parallelization.gateway.AgentProperties;
import com.agenticsystemdesign.parallelization.gateway.ModelAdapter;
import com.agenticsystemdesign.parallelization.gateway.ModelGateway;
import com.agenticsystemdesign.parallelization.gateway.OllamaModel;
import com.agenticsystemdesign.parallelization.run.Run;
import com.agenticsystemdesign.parallelization.run.Runs;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** What a request starts with: a run that pays for it, and the gateway to the model, with the faults it asked for. */
@Component
class RequestSetup {

    record Setup(Run run, ModelGateway gateway) { }

    private final Runs runs;
    private final ModelAdapter model;
    private final ModelGateway gateway;
    private final Optional<HangingServer> hangingServer;
    private final AgentProperties agent;
    private final RestClient.Builder restClient;
    private final JsonMapper json;

    RequestSetup(Runs runs, ModelAdapter model, ModelGateway gateway, Optional<HangingServer> hangingServer,
                 AgentProperties agent, RestClient.Builder restClient, JsonMapper json) {
        this.runs = runs;
        this.model = model;
        this.gateway = gateway;
        this.hangingServer = hangingServer;
        this.agent = agent;
        this.restClient = restClient;
        this.json = json;
    }

    /** @param branches the ids a fault may be aimed at; any other is refused, or a typo would mean "no fault" */
    Setup start(Double budgetUsd, Map<String, Fault> faults, List<String> branches) {
        if (faults != null && (!branches.containsAll(faults.keySet()) || faults.containsValue(null))) {
            throw badRequest("a fault is HANG or ERROR, aimed at one of " + branches + ", not " + faults);
        }
        boolean faulty = faults != null && !faults.isEmpty();
        if (faulty && hangingServer.isEmpty()) {
            throw badRequest("faults are switched off (agent.demo.faults)");
        }
        Run run = start(budgetUsd);
        return new Setup(run, faulty ? faultyGateway(run, faults, hangingServer.get()) : gateway);
    }

    private Run start(Double budgetUsd) {
        try {
            return runs.start(budgetUsd, null);
        } catch (IllegalArgumentException e) {
            throw badRequest(e.getMessage());
        }
    }

    private ModelGateway faultyGateway(Run run, Map<String, Fault> faults, HangingServer server) {
        AgentProperties.ModelSettings settings = agent.model();
        ModelAdapter faulty = new FaultInjectingModel(model, faults, branch -> new OllamaModel(restClient, json,
                server.baseUrl(run.id(), branch), settings.name(), settings.contextWindow(),
                agent.connectTimeout(), agent.responseTimeout()));
        return new ModelGateway(faulty, settings.price(), settings.contextWindow(), agent.retry());
    }

    static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
