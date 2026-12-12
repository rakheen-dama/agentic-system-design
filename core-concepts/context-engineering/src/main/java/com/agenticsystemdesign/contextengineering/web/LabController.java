package com.agenticsystemdesign.contextengineering.web;

import com.agenticsystemdesign.contextengineering.checks.ContextChecks;
import com.agenticsystemdesign.contextengineering.context.CacheLab;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Experiments that stand on their own: one gateway call, the cache lab, the live context checks. */
@RestController
class LabController {

    private final ModelGateway gateway;
    private final CacheLab cacheLab;
    private final ContextChecks checks;

    LabController(ModelGateway gateway, CacheLab cacheLab, ContextChecks checks) {
        this.gateway = gateway;
        this.cacheLab = cacheLab;
        this.checks = checks;
    }

    record Complete(String system, String user) { }

    record Lab(List<CacheLab.Scenario> scenarios) { }

    @PostMapping("/llm/complete")
    ModelResponse complete(@RequestBody Complete body, @RequestAttribute(RunInterceptor.RUN_ID) String runId) {
        return gateway.complete(ModelRequest.of(runId, "complete", List.of(
                Message.system(body.system() == null ? "You are a helpful assistant." : body.system()),
                Message.user(body.user()))).withMaxOutputTokens(300));
    }

    @PostMapping("/context/cache-lab")
    List<CacheLab.Result> cacheLab(@RequestBody(required = false) Lab body,
                                   @RequestAttribute(RunInterceptor.RUN_ID) String runId) {
        List<CacheLab.Scenario> scenarios = body == null || body.scenarios() == null || body.scenarios().isEmpty()
                ? List.of(CacheLab.Scenario.values()) : body.scenarios();
        return cacheLab.run(runId, scenarios);
    }

    @PostMapping("/checks/context")
    List<ContextChecks.CaseResult> checks(@RequestParam(defaultValue = "3") int repeats,
                                          @RequestAttribute(RunInterceptor.RUN_ID) String runId) {
        return checks.run(runId, Math.max(1, Math.min(repeats, 5)));
    }
}
