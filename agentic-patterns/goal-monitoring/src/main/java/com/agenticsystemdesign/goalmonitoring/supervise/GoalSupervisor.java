package com.agenticsystemdesign.goalmonitoring.supervise;

import com.agenticsystemdesign.goalmonitoring.agent.AgentTurn;
import com.agenticsystemdesign.goalmonitoring.agent.InjectedTurn;
import com.agenticsystemdesign.goalmonitoring.agent.Prompts;
import com.agenticsystemdesign.goalmonitoring.agent.RotaAgent;
import com.agenticsystemdesign.goalmonitoring.agent.RotaTools;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.RotaDraft;
import com.agenticsystemdesign.goalmonitoring.gateway.Message;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelException;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import com.agenticsystemdesign.goalmonitoring.goal.RotaProbe;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.Close;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.GoOn;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.HandOver;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.RefuseClaim;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.Stop;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.TellGaps;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.UndoTurn;
import com.agenticsystemdesign.goalmonitoring.monitor.Monitor;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.monitor.ProgressLedger;
import com.agenticsystemdesign.goalmonitoring.run.LimitException;
import com.agenticsystemdesign.goalmonitoring.run.Run;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport.Turn;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.Achieved;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.Claimed;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.HandedOver;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.Stopped;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The loop around the agent: let it take a turn, measure the rota, write the measurement down, ask the monitor, do what
 * it says. The rota is measured at every level, also where nobody looks at the result until the run is over.
 */
@Component
public class GoalSupervisor {

    private final RotaAgent agent;

    public GoalSupervisor(RotaAgent agent) {
        this.agent = agent;
    }

    /** @param injected a first turn played by the harness (demo only), or null */
    public GoalReport run(Run run, GoalContract contract, Rota start, Oversight oversight, InjectedTurn injected) {
        contract.checkStart(start);
        return new Supervision(run, contract, start, oversight).untilItEnds(injected);
    }

    /** One run. */
    private final class Supervision {

        private final Run run;
        private final GoalContract contract;
        private final Oversight oversight;
        private final RotaDraft draft;
        private final RotaTools tools;
        private final ProgressLedger ledger;
        private final List<Message> conversation;
        private final List<Turn> turns = new ArrayList<>();

        Supervision(Run run, GoalContract contract, Rota start, Oversight oversight) {
            this.run = run;
            this.contract = contract;
            this.oversight = oversight;
            this.draft = new RotaDraft(start);
            this.tools = new RotaTools(contract.festival(), draft); // the facts and the draft, not the contract
            this.ledger = new ProgressLedger(RotaProbe.measure(contract, start));
            this.conversation = new ArrayList<>(Prompts.opening(contract, start));
        }

        GoalReport untilItEnds(InjectedTurn injected) {
            int startGaps = ledger.last().gaps().size();
            return GoalReport.of(run, loop(injected), startGaps, turns);
        }

        private Outcome loop(InjectedTurn injected) {
            try {
                for (int turn = 1; turn <= contract.maxTurns(); turn++) {
                    Rota before = draft.snapshot();
                    AgentTurn taken = turn == 1 && injected != null
                            ? agent.play(injected, conversation, tools) : agent.take(run, conversation, tools);
                    Outcome end = judge(taken, before);
                    if (end != null) {
                        return end;
                    }
                }
            } catch (LimitException | ModelException e) {
                return new Stopped(returned(), e.getMessage());
            }
            throw new IllegalStateException("the monitor let a run go on after its last turn");
        }

        /** Returns how the run ends, or null when the agent gets another turn. */
        private Outcome judge(AgentTurn taken, Rota before) {
            Measurement measured = RotaProbe.measure(contract, draft.snapshot());
            ledger.add(measured);
            run.record("MEASURE", Map.of("turn", ledger.turns(), "gaps", measured.gapTexts(),
                    "brokenPromises", measured.brokenPromises()));
            if (oversight == Oversight.CLAIM && taken.claimed()) {
                note(taken, measured, List.of());
                return new Claimed(taken.claim(), measured);
            }
            List<String> interventions = new ArrayList<>();
            List<String> undone = List.of();
            Intervention next = ask(taken, interventions);
            if (next instanceof UndoTurn(List<String> brokenPromises)) {
                undone = brokenPromises;
                draft.restore(before);
                ledger.replaceLast(RotaProbe.measure(contract, before));
                next = ask(taken, interventions); // the turn still counts, and it may have been one too many
            }
            note(taken, measured, interventions);
            return switch (next) {
                case Close(Measurement.Proof proof) -> new Achieved(proof);
                case HandOver(String why) -> new HandedOver(ledger.best(), why);
                case Stop(String why) -> new Stopped(returned(), why);
                case UndoTurn _ -> throw new IllegalStateException("the rota before a turn broke a promise");
                case RefuseClaim _, TellGaps _, GoOn _ -> {
                    answer(taken, undone, next instanceof TellGaps);
                    yield null;
                }
            };
        }

        private Intervention ask(AgentTurn taken, List<String> interventions) {
            Intervention next = Monitor.next(oversight, contract, ledger, taken.claimed());
            interventions.add(next.label());
            run.record("INTERVENE", Map.of("turn", ledger.turns(), "what", next.label()));
            return next;
        }

        /** What the agent hears before its next turn. Tool results come first: every call needs one. */
        private void answer(AgentTurn taken, List<String> undone, boolean tellGaps) {
            taken.finishCalls().forEach(call ->
                    conversation.add(Message.toolResult(call, Prompts.refusedClaim(contract, ledger.last()))));
            if (!undone.isEmpty()) {
                conversation.add(Message.user(Prompts.undone(contract, undone)));
            }
            if (tellGaps) {
                conversation.add(Message.user(Prompts.toldGaps(contract, ledger.last())));
            }
        }

        private void note(AgentTurn taken, Measurement measured, List<String> interventions) {
            turns.add(new Turn(ledger.turns(), taken.changes(), taken.notes(), taken.claim(),
                    ledger.last().gaps().size(), ledger.closed().stream().map(Object::toString).toList(),
                    ledger.opened().stream().map(Object::toString).toList(), measured.brokenPromises(),
                    List.copyOf(interventions)));
        }

        /** Only a monitored run goes back to its best rota. The others return what the agent left behind. */
        private Measurement returned() {
            return oversight == Oversight.MONITOR ? ledger.best() : ledger.last();
        }
    }
}
