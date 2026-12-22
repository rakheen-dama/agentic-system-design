package com.agenticsystemdesign.resourceawareoptimization.web;

import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderBook;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import com.agenticsystemdesign.resourceawareoptimization.queue.Policy;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner.QueueResult;
import com.agenticsystemdesign.resourceawareoptimization.queue.Reply;
import com.agenticsystemdesign.resourceawareoptimization.queue.Tiers;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.report.Answers;
import com.agenticsystemdesign.resourceawareoptimization.report.PolicyReport;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import com.agenticsystemdesign.resourceawareoptimization.run.Runs;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The order desk over HTTP. A run is synchronous: one request is one queue, and a thinking queue takes minutes. */
@RestController
class QueueController {

    /** @param budgetDollars which kind {@code budgetUsd} counts: "shadow", or "shadow + billed" with Claude */
    /**
     * A run, as JSON only: a page on another site can't send that without the browser asking first.
     *
     * @param set       "queue" (the default) or "fresh"
     * @param budgetUsd can only lower the configured cap; null means the cap
     */
    record QueueRequest(Policy policy, String set, Double budgetUsd) { }

    record QueueView(String runId, Policy policy, double budgetUsd, String budgetDollars, List<ReplyView> replies,
                     PolicyReport report) { }

    record ReplyView(String id, Reply.Status status, Reply.Service service, String text, List<AttemptView> attempts) { }

    /** @param dollars which kind {@code costUsd} is: "shadow" or "billed" */
    record AttemptView(Tier.Id tier, Attempt.Outcome outcome, List<String> lines, String reason, double costUsd,
                       String dollars, int outputTokens, long modelMs) { }

    private final OrderBook book;
    private final Runs runs;
    private final Tiers tiers;
    private final QueueRunner runner;

    QueueController(OrderBook book, Runs runs, Tiers tiers, QueueRunner runner) {
        this.book = book;
        this.runs = runs;
        this.tiers = tiers;
        this.runner = runner;
    }

    /** The order forms, without the right answers. */
    @GetMapping("/orders")
    List<Order> orders(@RequestParam(defaultValue = "queue") String set) {
        try {
            return book.orders(set);
        } catch (IllegalArgumentException e) {
            throw badRequest(e);
        }
    }

    @PostMapping(value = "/queue/run", consumes = MediaType.APPLICATION_JSON_VALUE)
    QueueView run(@RequestBody QueueRequest request) {
        Policy policy = request.policy();
        if (policy == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "a run needs a policy");
        }
        List<Order> orders = orders(request.set() == null ? "queue" : request.set());
        Run run;
        try {
            tiers.of(policy);
            run = runs.start(request.budgetUsd(), null);
        } catch (IllegalArgumentException e) {
            throw badRequest(e);
        }
        QueueResult result = runner.run(run, orders, policy);
        return new QueueView(run.id(), policy, result.totals().budgetUsd(), policy.dollars(),
                result.replies().stream().map(QueueController::view).toList(),
                PolicyReport.of(result, new Answers(book.rightUnits())));
    }

    private static ReplyView view(Reply reply) {
        return new ReplyView(reply.order().id(), reply.status(), reply.service(), reply.text(),
                reply.attempts().stream().map(QueueController::view).toList());
    }

    private static AttemptView view(Attempt attempt) {
        return new AttemptView(attempt.tier(), attempt.outcome(), attempt.verdict() == null ? List.of()
                : attempt.verdict().lines().stream().map(OrderLine::text).toList(), attempt.reason(),
                attempt.costUsd(), attempt.tier().dollars(), attempt.outputTokens(), attempt.modelMs());
    }

    private static ResponseStatusException badRequest(IllegalArgumentException e) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
    }
}
