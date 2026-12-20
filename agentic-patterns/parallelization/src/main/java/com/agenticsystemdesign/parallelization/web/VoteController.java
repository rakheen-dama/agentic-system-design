package com.agenticsystemdesign.parallelization.web;

import com.agenticsystemdesign.parallelization.ParallelizationProperties;
import com.agenticsystemdesign.parallelization.demo.FaultInjectingModel.Fault;
import com.agenticsystemdesign.parallelization.fanout.BranchResult;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Done;
import com.agenticsystemdesign.parallelization.fanout.Coverage.Gap;
import com.agenticsystemdesign.parallelization.fanout.FanOut;
import com.agenticsystemdesign.parallelization.fanout.Limits;
import com.agenticsystemdesign.parallelization.vote.Majority;
import com.agenticsystemdesign.parallelization.vote.NaiveVote;
import com.agenticsystemdesign.parallelization.vote.Question;
import com.agenticsystemdesign.parallelization.vote.VoteOutcome;
import com.agenticsystemdesign.parallelization.vote.VoteOutcome.Decision;
import com.agenticsystemdesign.parallelization.vote.Voter;
import com.agenticsystemdesign.parallelization.vote.Voter.Ballot;
import com.agenticsystemdesign.parallelization.web.RequestSetup.Setup;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Voting, whole: the same question several times, side by side, then code counts. */
@RestController
class VoteController {

    /** @param faults optional, by vote: {"vote-3": "ERROR"} */
    record VoteRequest(Map<String, Fault> faults) { }

    /**
     * @param reasons        what each counted vote said
     * @param amongSurvivors what the same ballots decide without the pattern
     */
    record VoteView(String runId, Decision decision, int yes, int no, List<Gap> missing, int askedFor,
                    List<String> reasons, Decision amongSurvivors) { }

    private final RequestSetup setup;
    private final Voter voter;
    private final Question question;
    private final FanOut fanOut;
    private final Limits limits;
    private final List<String> asked;

    VoteController(RequestSetup setup, Voter voter, Question question, FanOut fanOut, Limits limits,
                   ParallelizationProperties settings) {
        this.setup = setup;
        this.voter = voter;
        this.question = question;
        this.fanOut = fanOut;
        this.limits = limits;
        this.asked = Voter.ids(settings.vote().votes());
    }

    @PostMapping("/votes")
    VoteView vote(@RequestBody(required = false) VoteRequest body) {
        Setup call = setup.start(null, body == null ? null : body.faults(), asked);
        List<BranchResult<Ballot>> ballots =
                fanOut.run(voter.branches(call.gateway(), call.run(), question, asked), limits);
        VoteOutcome outcome = Majority.decide(asked, ballots);
        List<String> reasons = new ArrayList<>();
        for (BranchResult<Ballot> ballot : ballots) {
            if (ballot instanceof Done<Ballot> done) {
                reasons.add(done.id() + (done.value().yes() ? " YES: " : " NO: ") + done.value().reasoning());
            }
        }
        return new VoteView(call.run().id(), outcome.decision(), outcome.yes(), outcome.no(), outcome.missing(),
                outcome.askedFor(), reasons, NaiveVote.amongSurvivors(outcome.yes(), outcome.no()));
    }
}
