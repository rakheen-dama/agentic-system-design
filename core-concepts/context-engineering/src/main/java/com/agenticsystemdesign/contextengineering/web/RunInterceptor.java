package com.agenticsystemdesign.contextengineering.web;

import com.agenticsystemdesign.contextengineering.AgentProperties;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Every request is a run, with its own budget and step cap. A client may send {@code X-Run-Id} to make
 * several requests share one run, and (when {@code agent.demo.allow-lower-limits} is on) lower the run's
 * limits with {@code X-Run-Budget-Usd} and {@code X-Max-Steps}. It can never raise them.
 */
public class RunInterceptor implements HandlerInterceptor {

    public static final String RUN_ID = "runId";

    private final RunBudget budget;
    private final AgentProperties props;

    public RunInterceptor(RunBudget budget, AgentProperties props) {
        this.budget = budget;
        this.props = props;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (request.getAttribute(RUN_ID) != null) {
            return true; // an async or error dispatch of a request that already has its run
        }
        if ("GET".equals(request.getMethod())) {
            return true; // reads make no model calls, so they get no run (it would sit in memory for nothing)
        }
        String runId = request.getHeader("X-Run-Id");
        if (runId == null || runId.isBlank() || !runId.matches("[A-Za-z0-9._-]{1,64}")) {
            runId = "run-" + UUID.randomUUID().toString().substring(0, 8);
        }
        Double budgetUsd = null;
        Integer maxSteps = null;
        if (props.demo().allowLowerLimits()) {
            budgetUsd = parse(request.getHeader("X-Run-Budget-Usd"), Double::valueOf);
            maxSteps = parse(request.getHeader("X-Max-Steps"), Integer::valueOf);
        }
        budget.open(runId, budgetUsd, maxSteps);
        request.setAttribute(RUN_ID, runId);
        response.setHeader("X-Run-Id", runId);
        return true;
    }

    private static <T> T parse(String value, java.util.function.Function<String, T> parser) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return parser.apply(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
