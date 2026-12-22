package com.agenticsystemdesign.a2a.desk.partner;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.desk.partner.Outcome.NotStarted;
import com.agenticsystemdesign.a2a.desk.partner.Outcome.Settled;
import com.agenticsystemdesign.a2a.desk.partner.Outcome.Unknown;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Failed;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Finished;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Lost;
import com.agenticsystemdesign.a2a.desk.partner.Reply.NoConnection;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Refused;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Seen;
import com.agenticsystemdesign.a2a.run.Run;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.junit.jupiter.api.Test;

/** Every way an order can go, with a scripted partner: what was asked of it, and what the hall may say in the end. */
class TaskFollowerTest {

    private static final Message ORDER = message("lunch", Message.Role.ROLE_USER);
    private static final Lost NOTHING_HEARD = new Lost("cut", null);
    private static final Task WORKING = task(TaskState.TASK_STATE_WORKING);
    private static final Task COMPLETED = task(TaskState.TASK_STATE_COMPLETED);
    private static final Task CANCELED = task(TaskState.TASK_STATE_CANCELED);

    /** Answers call after call from a list, and writes down what it was asked. */
    private static final class ScriptedPartner implements Partner {
        private final List<Reply> replies;
        private final List<String> asked = new ArrayList<>();
        private boolean promises = true;
        private int callsUntilTheTimeIsUp = Integer.MAX_VALUE;

        private ScriptedPartner(Reply... replies) {
            this.replies = new ArrayList<>(List.of(replies));
        }

        private Reply next(String call) {
            asked.add(call);
            return replies.removeFirst();
        }

        @Override
        public String name() {
            return "Stub";
        }

        @Override
        public boolean recognisesRepeats() {
            return promises;
        }

        @Override
        public Reply send(Message order) {
            assertThat(order).as("the same object every time").isSameAs(ORDER);
            return next("send");
        }

        @Override
        public Reply subscribe(String taskId) {
            return next("subscribe " + taskId);
        }

        @Override
        public Reply get(String taskId) {
            return next("get " + taskId);
        }

        @Override
        public Reply cancel(String taskId) {
            return next("cancel " + taskId);
        }

        @Override
        public Duration timeLeft() {
            return asked.size() < callsUntilTheTimeIsUp ? Duration.ofMinutes(1) : Duration.ZERO;
        }
    }

    private ScriptedPartner partner;
    private Run run;

    private Outcome follow(Reply... replies) {
        return follow(new ScriptedPartner(replies));
    }

    private Outcome follow(ScriptedPartner partner) {
        this.partner = partner;
        run = new Run("test", 1, 1);
        Outcome outcome = new TaskFollower(partner, ORDER, run, Duration.ofNanos(1)).follow();
        assertThat(partner.replies).as("replies nobody asked for").isEmpty();
        return outcome;
    }

    @Test
    void nothingStartedIsOnlySaidWhenNothingCanHave() {
        assertThat(follow(new Refused("HTTP 401"))).isEqualTo(new NotStarted("HTTP 401"));
        assertThat(follow(new NoConnection(), new NoConnection(), new Refused("HTTP 403")))
                .isEqualTo(new NotStarted("HTTP 403"));
        assertThat(follow(new NoConnection(), new NoConnection(), new NoConnection(), new NoConnection(),
                new NoConnection())).isEqualTo(new NotStarted("no answer in time"));

        assertThat(follow(NOTHING_HEARD, new Refused("HTTP 401"))).isEqualTo(new Unknown(null, "HTTP 401"));
        assertThat(follow(NOTHING_HEARD, new NoConnection(), new NoConnection(), new Refused("HTTP 401")))
                .isInstanceOf(Unknown.class);
        assertThat(follow(new NoConnection(), NOTHING_HEARD, new NoConnection(), new NoConnection(),
                new NoConnection())).isInstanceOf(Unknown.class);
        assertThat(follow(new Failed("a message instead of a task"))).isInstanceOf(Unknown.class);
        assertThat(follow(new Lost("cut", WORKING), new Refused("HTTP 401"))).isEqualTo(new Unknown("t", "HTTP 401"));
        // an order the kitchen really finds invalid looks like an answer we can't read
        assertThat(follow(NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD))
                .isEqualTo(new Unknown(null, "no answer in time"));
        assertThat(partner.asked).hasSize(5).containsOnly("send");
    }

    @Test
    void withoutThePromiseAnOrderIsSentOnce() {
        ScriptedPartner anybody = new ScriptedPartner(NOTHING_HEARD);
        anybody.promises = false;
        assertThat(follow(anybody)).isEqualTo(new Unknown(null, "cut"));

        ScriptedPartner withATask = new ScriptedPartner(new Lost("cut", WORKING), NOTHING_HEARD, new Seen(COMPLETED));
        withATask.promises = false;
        assertThat(follow(withATask)).as("once we know the task, there is nothing to repeat")
                .isEqualTo(new Settled(COMPLETED, ""));
        assertThat(partner.asked).containsExactly("send", "subscribe t", "subscribe t");

        ScriptedPartner nobodyThere = new ScriptedPartner(new NoConnection(), new Seen(COMPLETED));
        nobodyThere.promises = false;
        assertThat(follow(nobodyThere)).as("nothing was sent, so this is no repeat").isInstanceOf(Settled.class);
    }

    @Test
    void aTaskThatIsKnownIsNeverSentAgain() {
        assertThat(follow(new Lost("cut", WORKING), new Seen(WORKING), new NoConnection(), new Finished(),
                new Seen(COMPLETED))).isEqualTo(new Settled(COMPLETED, ""));
        assertThat(partner.asked).containsExactly("send", "subscribe t", "subscribe t", "subscribe t", "get t");

        assertThat(follow(new Lost("cut", WORKING), new Failed("task not found"))).as("the kitchen has forgotten it")
                .isEqualTo(new Unknown("t", "task not found"));
        assertThat(follow(new Lost("cut", WORKING), new Finished(), new Lost("silent", null)))
                .isInstanceOf(Unknown.class);
        assertThat(follow(new Lost("cut", WORKING), new Finished(), new Seen(WORKING))).isInstanceOf(Unknown.class);
        assertThat(follow(new Lost("cut", WORKING), NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD,
                NOTHING_HEARD, new Seen(CANCELED))).isEqualTo(new Settled(CANCELED, "no answer in time"));
        assertThat(partner.asked).last().isEqualTo("cancel t");
    }

    @Test
    void whenTheTimeIsUpThePartnersRecordDecides() {
        record Case(Reply toTheCancel, Reply toTheGet, Outcome outcome) { }
        for (Case c : List.of(new Case(new Seen(CANCELED), null, new Settled(CANCELED, "no answer in time")),
                new Case(new Finished(), new Seen(COMPLETED), new Settled(COMPLETED, "")),
                new Case(new Finished(), NOTHING_HEARD, new Unknown("t", "no answer in time")),
                new Case(new Seen(WORKING), null, new Unknown("t", "no answer in time")),
                new Case(new Refused("HTTP 401"), null, new Unknown("t", "no answer in time")),
                new Case(new Lost("silent", null), null, new Unknown("t", "no answer in time")),
                new Case(new NoConnection(), null, new Unknown("t", "no answer in time")),
                new Case(new Failed("task not found"), null, new Unknown("t", "no answer in time")))) {
            ScriptedPartner slow = new ScriptedPartner(new Lost("no end in time", WORKING), c.toTheCancel());
            if (c.toTheGet() != null) {
                slow.replies.add(c.toTheGet());
            }
            slow.callsUntilTheTimeIsUp = 1;
            assertThat(follow(slow)).as("cancel -> " + c.toTheCancel()).isEqualTo(c.outcome());
        }
    }

    @Test
    void aQuestionIsCancelledAndQuoted() {
        Task asks = Task.builder(WORKING).status(new TaskStatus(TaskState.TASK_STATE_INPUT_REQUIRED,
                message("Indoors\nor outdoors?" + "!".repeat(200), Message.Role.ROLE_AGENT), null)).build();
        assertThat(follow(new Seen(asks), new Seen(CANCELED))).isInstanceOfSatisfying(Settled.class, settled -> {
            assertThat(settled.task()).isEqualTo(CANCELED);
            assertThat(settled.why()).startsWith("it asked: Indoors or outdoors?!!").hasSizeLessThan(100);
        });
        assertThat(partner.asked).containsExactly("send", "cancel t");
    }

    @Test
    void aPartnersTaskIdIsWrittenDownFitToShow() {
        Task odd = Task.builder(WORKING).id("\u001b]0;pwned\u0007\u001b[2J" + "x".repeat(300)).build();
        follow(new Lost("cut", odd), NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD, NOTHING_HEARD,
                new Seen(CANCELED));
        assertThat(partner.asked.get(1)).as("the partner gets its own id back").isEqualTo("subscribe " + odd.id());
        assertThat(run.trace()).filteredOn(event -> event.data().containsKey("taskId")).hasSize(6)
                .allSatisfy(event -> assertThat(String.valueOf(event.data().get("taskId")))
                        .doesNotContain("\u001b", "\u0007").hasSizeLessThanOrEqualTo(80));
    }

    private static Task task(TaskState state) {
        return Task.builder().id("t").contextId("c").status(new TaskStatus(state)).build();
    }

    private static Message message(String text, Message.Role role) {
        return Message.builder().role(role).parts(List.of(new TextPart(text))).build();
    }
}
