package com.agenticsystemdesign.personalassistant.broker;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Races on one action's row, released together many times. Each move is a conditional UPDATE from the state it must
 * be in, so whichever lands second finds the row moved: a voided action never runs, and an action runs at most once.
 */
class ApproveVoidRaceTest extends AssistantTestSupport {

    private static final int ROUNDS = 15;

    @Autowired Broker broker;
    @Autowired BrokerActivities executor;
    @Autowired ActionStore actions;
    @Autowired Vault vault;
    @Autowired AgentProperties properties;
    @Autowired TransactionTemplate tx;
    @Autowired JsonMapper json;

    @Test
    void anApprovalRacingAVoidNeverLetsTheVoidedActionRun() throws Exception {
        Persona maya = newUser();
        BrokerSession session = cellOf(maya).broker();
        for (int i = 0; i < ROUNDS; i++) {
            String task = maya.userId() + "-" + i;
            ActionView card = session.propose(email(task));
            var outcome = race(
                    () -> broker.decide(maya.userId(), card.actionId(), true, card.bindingHash()).status(),
                    () -> session.voidPending(task, "the user changed the request"));
            // The approval either found the action VOIDED (409), or landed first and was voided with it: its answer
            // is the action as it is by then, APPROVED or already VOIDED.
            if (outcome.get(0) == ApprovalConflictException.class) {
                assertThat(statuses(card.actionId())).containsExactly("AWAITING_APPROVAL", "VOIDED");
            } else {
                assertThat(outcome.get(0)).isIn(ActionStatus.APPROVED, ActionStatus.VOIDED);
                assertThat(statuses(card.actionId())).containsExactly("AWAITING_APPROVAL", "APPROVED", "VOIDED");
            }
            assertThat(executor.execute(card.actionId()).status()).isEqualTo(ActionStatus.VOIDED);
            assertThat(transitionsChain(card.actionId())).isTrue();
        }
        assertThat(world.mailFrom(maya.email())).isEmpty();
    }

    /** The narrowest gap of that race, held open: the void lands after the approval and before its answer is read. */
    @Test
    void anApprovalVoidedBeforeItsAnswerIsReadAnswersVoided() throws Exception {
        Persona maya = newUser();
        BrokerSession session = cellOf(maya).broker();
        String task = maya.userId() + "-1";
        ActionView card = session.propose(email(task));
        var voidedAtOnce = new ActionStore(control, tx, json) {
            @Override
            boolean decide(String userId, String actionId, boolean approve, String bindingHash) {
                boolean moved = super.decide(userId, actionId, approve, bindingHash);
                session.voidPending(task, "the user changed the request");
                return moved;
            }
        };
        ActionView answer = new Broker(voidedAtOnce, vault, world, properties)
                .decide(maya.userId(), card.actionId(), true, card.bindingHash());
        assertThat(answer.status()).isEqualTo(ActionStatus.VOIDED); // the page draws the card from this answer
        assertThat(statuses(card.actionId())).containsExactly("AWAITING_APPROVAL", "APPROVED", "VOIDED");
        assertThat(executor.execute(card.actionId()).status()).isEqualTo(ActionStatus.VOIDED);
        assertThat(world.mailFrom(maya.email())).isEmpty();
    }

    @Test
    void theExecutorAndAVoidRacingOnAnApprovedActionExactlyOneWins() throws Exception {
        Persona maya = newUser();
        BrokerSession session = cellOf(maya).broker();
        int done = 0;
        for (int i = 0; i < ROUNDS; i++) {
            String task = maya.userId() + "-" + i;
            ActionView card = session.propose(email(task));
            broker.decide(maya.userId(), card.actionId(), true, card.bindingHash());
            race(() -> executor.execute(card.actionId()).status(),
                    () -> session.voidPending(task, "the user changed the request"));
            ActionStatus last = session.status(card.actionId()).status();
            assertThat(last).isIn(ActionStatus.DONE, ActionStatus.VOIDED);
            done += last == ActionStatus.DONE ? 1 : 0;
            assertThat(world.mailFrom(maya.email())).hasSize(done); // sent exactly when it is DONE
            assertThat(transitionsChain(card.actionId())).isTrue();
        }
    }

    @Test
    void aRetryNeverSendsWhileAnEarlierAttemptMayStillBeSending() throws Exception {
        Persona maya = newUser();
        BrokerSession session = cellOf(maya).broker();
        ActionView card = session.propose(email(maya.userId() + "-1"));
        broker.decide(maya.userId(), card.actionId(), true, card.bindingHash());
        // An attempt has claimed the action and is still in its provider call (Temporal's start-to-close passed, so a
        // retry starts alongside it): the retry must not recover it yet.
        assertThat(actions.claim(card.actionId(), card.bindingHash(), java.time.Instant.now())).isTrue();
        var outcome = race(() -> executor.execute(card.actionId()).status(),
                () -> executor.execute(card.actionId()).status());
        assertThat(outcome).allMatch(o -> o instanceof Class<?> c && Throwable.class.isAssignableFrom(c));
        assertThat(world.mailFrom(maya.email())).isEmpty();
        assertThat(session.status(card.actionId()).status()).isEqualTo(ActionStatus.EXECUTING);
    }

    private static ActionProposal email(String task) {
        return new ActionProposal(task, "call-1", ActionKind.SEND_EMAIL,
                Map.of("to", "sam@example.com", "subject", "Dinner " + task, "body", "Friday?"));
    }

    /** Runs both at once; each result is the value, or the exception's class. */
    private static List<Object> race(Callable<?> a, Callable<?> b) throws InterruptedException {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Object>> futures = List.of(a, b).stream().map(task -> pool.submit((Callable<Object>) () -> {
                start.await();
                return task.call();
            })).toList();
            start.countDown();
            return futures.stream().map(f -> {
                try {
                    return f.get();
                } catch (ExecutionException e) {
                    return e.getCause().getClass();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }).toList();
        }
    }

    private List<String> statuses(String actionId) {
        return control.sql("select to_status from action_transitions where action_id = :id order by id")
                .param("id", actionId).query(String.class).list();
    }

    /** Each transition starts where the one before ended: no move was applied from a stale state. */
    private boolean transitionsChain(String actionId) {
        var moves = control.sql("select from_status, to_status from action_transitions where action_id = :id order by id")
                .param("id", actionId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        for (int i = 1; i < moves.size(); i++) {
            if (!moves.get(i)[0].equals(moves.get(i - 1)[1])) {
                return false;
            }
        }
        return moves.getFirst()[0] == null;
    }
}
