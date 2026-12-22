package com.agenticsystemdesign.resourceawareoptimization.report;

import com.agenticsystemdesign.resourceawareoptimization.queue.Policy;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner.QueueResult;
import com.agenticsystemdesign.resourceawareoptimization.queue.Reply;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt.Outcome;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * What a policy got for its money, in counts. The right answers are known here, and only here, so the report can also
 * count what the check let through.
 *
 * @param right          accepted, and equal to the right answer
 * @param wrong          accepted and not equal: it slipped past the check, and no tier was asked again
 * @param toPerson       read, but nothing was accepted
 * @param ofWhichRight   of those, the orders with a right reading among the drafts: the check's false alarms
 * @param shadowUsd      what the local tiers would have cost at the configured price; nobody is billed
 * @param billedUsd      real money
 * @param modelSeconds   how long the models worked on the replies that came back
 * @param perRightOrder  null when no order was right
 * @param cheapFirst     null unless the policy has two tiers and both were used
 */
public record PolicyReport(Policy policy, int orders, int right, int wrong, int toPerson, int ofWhichRight,
                           int notRead, double shadowUsd, double billedUsd, double modelSeconds,
                           PerRightOrder perRightOrder, List<TierRow> tiers, CheapFirst cheapFirst) {

    public record PerRightOrder(double shadowUsd, double billedUsd) { }

    /**
     * @param sent          readings paid for, usable or not
     * @param passed        readings that passed the check, the wrong ones among them included
     * @param dollars       which kind {@code meanUsd} is: "shadow" or "billed"
     * @param medianModelMs over the readings sent
     */
    public record TierRow(Tier.Id tier, int sent, int passed, double meanUsd, String dollars, double medianModelMs) { }

    /**
     * Is trying the first tier first worth it? Doing so costs c1 + (1 - p) x c2 an order, against c2, which is less
     * as long as p is above c1 / c2.
     */
    public record CheapFirst(double sharePassed, double costRatio, String meaning) { }

    public static PolicyReport of(QueueResult result, Answers answers) {
        List<Reply> replies = result.replies();
        List<Attempt> attempts = replies.stream().flatMap(reply -> reply.attempts().stream()).toList();
        int right = count(replies, reply -> accepted(reply) && answers.right(reply.order().id(), reply.lines()));
        double shadowUsd = usd(attempts, false);
        double billedUsd = usd(attempts, true);
        List<TierRow> tiers = result.policy().tiers().stream().map(id -> row(id, attempts)).toList();
        Predicate<Reply> toPerson = reply -> !accepted(reply) && reply.service() != Reply.Service.NOT_READ;
        return new PolicyReport(result.policy(), replies.size(), right,
                count(replies, PolicyReport::accepted) - right,
                count(replies, toPerson),
                count(replies, toPerson.and(reply -> reply.drafts().stream()
                        .anyMatch(draft -> answers.right(reply.order().id(), draft)))),
                count(replies, reply -> reply.service() == Reply.Service.NOT_READ),
                shadowUsd, billedUsd, attempts.stream().mapToLong(Attempt::modelMs).sum() / 1000.0,
                right == 0 ? null : new PerRightOrder(shadowUsd / right, billedUsd / right), tiers, cheapFirst(tiers));
    }

    private static TierRow row(Tier.Id id, List<Attempt> attempts) {
        List<Attempt> sent = attempts.stream().filter(attempt -> attempt.tier() == id && attempt.sent()).toList();
        int passed = (int) sent.stream().filter(attempt -> attempt.outcome() == Outcome.PASSED).count();
        return new TierRow(id, sent.size(), passed, sent.stream().mapToDouble(Attempt::costUsd).average().orElse(0),
                id.dollars(), median(sent.stream().mapToLong(Attempt::modelMs).sorted().toArray()));
    }

    private static CheapFirst cheapFirst(List<TierRow> tiers) {
        if (tiers.size() != 2 || tiers.stream().anyMatch(tier -> tier.sent() == 0)) {
            return null;
        }
        TierRow first = tiers.getFirst();
        double costRatio = first.meanUsd() / tiers.getLast().meanUsd();
        return new CheapFirst((double) first.passed() / first.sent(), costRatio,
                "trying %s first pays while more than %s%% of its readings pass".formatted(first.tier(),
                        new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(100 * costRatio)));
    }

    private static boolean accepted(Reply reply) {
        return reply.status() == Reply.Status.ACCEPTED;
    }

    private static int count(List<Reply> replies, Predicate<Reply> which) {
        return (int) replies.stream().filter(which).count();
    }

    private static double usd(List<Attempt> attempts, boolean billed) {
        return attempts.stream().filter(attempt -> attempt.tier().billed() == billed)
                .mapToDouble(Attempt::costUsd).sum();
    }

    private static double median(long[] sorted) {
        int half = sorted.length / 2;
        return sorted.length == 0 ? 0 : sorted.length % 2 == 1 ? sorted[half] : (sorted[half - 1] + sorted[half]) / 2.0;
    }
}
