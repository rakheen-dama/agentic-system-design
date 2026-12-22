package com.agenticsystemdesign.goalmonitoring.supervise;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.ScriptedAgent;
import com.agenticsystemdesign.goalmonitoring.festival.Festival;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios.Scenario;
import com.agenticsystemdesign.goalmonitoring.gateway.Message;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelException;
import com.agenticsystemdesign.goalmonitoring.gateway.ToolCall;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport.Turn;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * The monitor's guarantee on paths nobody thought of: agents that move, talk, claim, garble their calls and break
 * promises at random, on the rota that can't be finished.
 */
class HandoverGuaranteeTest {

    private final Scenario promised = Scenarios.find("promised");
    private final Festival festival = promised.festival();

    @Test
    void noRunIsHandedOverUnlessItsAgentWasSentTheMeasurementSinceItsLastNewBest() {
        int handedOver = 0;
        for (int seed = 0; seed < 500; seed++) {
            Random random = new Random(seed);
            ScriptedAgent agent = new ScriptedAgent();
            agent.model.respondWith(request -> {
                if (random.nextInt(10) == 0) {
                    throw new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "garbled", null);
                }
                return ScriptedAgent.turn(randomTurn(random));
            });
            GoalReport report = agent.run(GoalContract.of(promised), promised.start(seed % 2 == 0 ? "A" : "B"),
                    Oversight.MONITOR);

            assertThat(report.brokenPromises()).as("seed %d", seed).isEmpty();
            assertThat(report.outcome()).as("seed %d: it can't be finished", seed).isIn("HANDED_OVER", "STOPPED");
            int best = report.startGaps();
            int bestTurn = 0;
            for (Turn turn : report.turns()) {
                if (turn.claim() != null) { // answered once: the refusal has the same measurement as the message
                    assertThat(turn.interventions()).as("seed %d", seed).doesNotContain("TELL_GAPS", "GO_ON");
                }
                if (turn.gaps() < best) {
                    best = turn.gaps();
                    bestTurn = turn.turn();
                }
            }
            assertThat(report.gaps()).as("seed %d: the best rota", seed).hasSize(best);
            assertThat(report.turns().size() - bestTurn).as("seed %d", seed).isLessThanOrEqualTo(6);
            List<Message> conversation = agent.model.received().getLast().messages();
            assertThat(conversation).as("seed %d: measured after the turn was undone", seed)
                    .noneMatch(m -> m.content().contains(", but has "));
            assertEveryCallIsAnsweredAtOnce(conversation);
            if (report.outcome().equals("HANDED_OVER")) {
                handedOver++;
                // Every call after the new best added to the conversation. What was sent in those calls counts.
                int known = agent.sent(bestTurn + 1).size();
                List<Message> sentSince = agent.sent(report.turns().size());
                assertThat(sentSince.subList(known, sentSince.size())).as("seed %d", seed)
                        .anyMatch(m -> m.content().contains("A check of the rota found:\n- "));
            }
        }
        assertThat(handedOver).as("runs that this says something about").isGreaterThan(100);
    }

    /** A provider refuses a conversation in which anything else comes between a tool call and its result. */
    private static void assertEveryCallIsAnsweredAtOnce(List<Message> conversation) {
        for (int i = 0; i < conversation.size(); i++) {
            List<String> calls = conversation.get(i).toolCalls().stream().map(ToolCall::id).toList();
            List<String> answered = conversation.subList(i + 1, i + 1 + calls.size()).stream()
                    .map(Message::toolCallId).toList();
            assertThat(answered).containsExactlyInAnyOrderElementsOf(calls);
        }
    }

    private String randomTurn(Random random) {
        return IntStream.rangeClosed(0, random.nextInt(3)).mapToObj(i -> {
            String shift = any(random, festival.shiftIds());
            return switch (random.nextInt(6)) {
                case 0 -> "-" + shift;
                case 1 -> "finish:done";
                default -> shift + "=" + any(random, festival.volunteerNames());
            };
        }).collect(Collectors.joining("; "));
    }

    private static String any(Random random, List<String> values) {
        return values.get(random.nextInt(values.size()));
    }
}
