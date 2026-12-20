package com.agenticsystemdesign.reflection.lab;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.check.CodeChecks;
import com.agenticsystemdesign.reflection.check.Texts;
import com.agenticsystemdesign.reflection.critic.Critic;
import com.agenticsystemdesign.reflection.critic.Criterion;
import com.agenticsystemdesign.reflection.critic.Finding;
import com.agenticsystemdesign.reflection.critic.Review;
import com.agenticsystemdesign.reflection.critic.ReviewPacket;
import com.agenticsystemdesign.reflection.critic.SharedContextCritic;
import com.agenticsystemdesign.reflection.gateway.Message;
import com.agenticsystemdesign.reflection.lab.DraftSet.Draft;
import com.agenticsystemdesign.reflection.loop.ReflectionLoop;
import com.agenticsystemdesign.reflection.loop.RunReport;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.run.Runs;
import com.agenticsystemdesign.reflection.write.Writer;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Two experiments on a labelled draft: what each critic says about it, and what the loop makes of it. */
@Component
public class DraftLab {

    /** Where the words of a quote come from. A critic that quotes the request isn't reading the notice. */
    public enum Origin { NOTICE, REQUEST, NEITHER, NO_QUOTE }

    public record QuotedAnswer(Criterion criterion, String verdict, String factId, String quote, Origin origin,
                               String why) { }

    /** @param answers the critic's first reply, as it gave it; @param findings what was left of it after the filter */
    public record CriticView(String runId, List<QuotedAnswer> answers, List<Finding> findings,
                             List<Review.Unproven> unproven) { }

    public record CriticsReport(Draft draft, CriticView shared, CriticView clean) { }

    /** Both ways of being wrong are counted: a wrong draft that wasn't mended, and a good one that was broken. */
    public enum Outcome { MENDED, STILL_WRONG, KEPT_GOOD, BROKEN }

    public record RevisionReport(Draft draft, Outcome outcome, RunReport run) { }

    private final Runs runs;
    private final Critic critic;
    private final SharedContextCritic sharedCritic;
    private final ReflectionLoop loop;
    private final TrapGrader traps;

    public DraftLab(Runs runs, Critic critic, SharedContextCritic sharedCritic, ReflectionLoop loop,
                    TrapGrader traps) {
        this.runs = runs;
        this.critic = critic;
        this.sharedCritic = sharedCritic;
        this.loop = loop;
        this.traps = traps;
    }

    /** The same notice and the same questions, in two contexts. */
    public CriticsReport critics(Brief brief, Draft draft) {
        ReviewPacket packet = ReviewPacket.of(brief, draft.text());
        List<Message> conversation = new ArrayList<>(Writer.conversation(brief));
        conversation.add(Message.assistant(draft.text()));
        Run shared = runs.start();
        CriticView sharedView = view(shared, sharedCritic.review(shared, conversation, packet), brief, draft);
        Run clean = runs.start();
        return new CriticsReport(draft, sharedView, view(clean, critic.review(clean, packet), brief, draft));
    }

    private static CriticView view(Run run, Review review, Brief brief, Draft draft) {
        return new CriticView(run.id(), review.answers().stream().map(a -> new QuotedAnswer(a.claim().criterion(),
                a.violated() ? "VIOLATED" : "OK", a.claim().factId(), a.claim().quote(),
                origin(a.claim().quote(), brief, draft), a.claim().why())).toList(),
                review.findings(), review.unproven());
    }

    static Origin origin(String quote, Brief brief, Draft draft) {
        if (quote.isBlank()) {
            return Origin.NO_QUOTE;
        }
        if (Texts.hasQuote(draft.text(), quote)) {
            return Origin.NOTICE;
        }
        return Texts.hasQuote(brief.request(), quote) ? Origin.REQUEST : Origin.NEITHER;
    }

    /** One loop that starts from the draft. */
    public RevisionReport revise(Brief brief, Draft draft) {
        RunReport report = loop.run(runs.start(), brief, draft.text());
        return new RevisionReport(draft, outcome(brief, draft, report.text()), report);
    }

    /** Any fault counts, not only the labelled one: a revision that trades one for another has mended nothing. */
    Outcome outcome(Brief brief, Draft start, String result) {
        boolean wrong = !CodeChecks.check(brief, result).isEmpty() || !traps.hits(brief.id(), result).isEmpty();
        if (start.violates() == null) {
            return wrong ? Outcome.BROKEN : Outcome.KEPT_GOOD;
        }
        return wrong ? Outcome.STILL_WRONG : Outcome.MENDED;
    }
}
