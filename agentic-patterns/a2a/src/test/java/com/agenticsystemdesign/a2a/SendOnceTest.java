package com.agenticsystemdesign.a2a;

import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.as;
import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.hear;
import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.message;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm;
import com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.Heard;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageRequest;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.InvalidParamsError;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendConfiguration;
import org.a2aproject.sdk.spec.UnsupportedOperationError;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.TaskState;
import org.junit.jupiter.api.Test;

/** Is a repeated message one task? The protocol says it may be, the SDK says no, this module says yes. */
class SendOnceTest {

    /** Does its work, whatever it is, when the test lets it. */
    private static final class Agent implements AgentExecutor {
        final AtomicInteger starts = new AtomicInteger();
        volatile CountDownLatch mayFinish = new CountDownLatch(0);

        @Override
        public void execute(RequestContext context, AgentEmitter out) {
            starts.incrementAndGet();
            out.submit();
            try {
                mayFinish.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                return;
            }
            out.complete();
        }
    }

    private static MessageSendParams configured(MessageSendParams params, boolean returnImmediately, Integer history) {
        return MessageSendParams.builder().message(params.message()).configuration(MessageSendConfiguration.builder()
                .returnImmediately(returnImmediately).historyLength(history).build()).build();
    }

    @Test
    void theSameMessageIsOneTaskWhereTheStockHandlerMakesTwo() throws Exception {
        Agent agent = new Agent();
        try (SdkInOneJvm sdk = new SdkInOneJvm(agent); ExecutorService halls = Executors.newCachedThreadPool()) {
            MessageSendParams order = message("order-1", "lunch for 40");

            Set<String> stock = new HashSet<>();
            for (int i = 0; i < 2; i++) {
                Heard heard = hear(() -> sdk.stock.onMessageSendStream(new SendStreamingMessageRequest("1", order),
                        as("wren-street")));
                heard.ended();
                stock.add(heard.taskId());
            }
            assertThat(stock).as("the SDK's handler never looks at the message id").hasSize(2);
            assertThat(agent.starts).hasValue(2);

            agent.starts.set(0);
            agent.mayFinish = new CountDownLatch(1);
            List<Future<Heard>> sends = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                sends.add(halls.submit(() -> sdk.stream("wren-street", order)));
            }
            Set<String> guarded = new HashSet<>();
            for (Future<Heard> send : sends) {
                guarded.add(send.get().taskId());
            }
            agent.mayFinish.countDown();
            for (Future<Heard> send : sends) {
                assertThat(send.get().ended()).last().isEqualTo(TaskState.TASK_STATE_COMPLETED);
            }
            Heard plain = sdk.plain("wren-street", order);
            assertThat(plain.ended()).as("a plain send of the same message").containsExactly(TaskState.TASK_STATE_COMPLETED);
            guarded.add(plain.taskId());
            Heard late = sdk.stream("wren-street", order);
            assertThat(late.ended()).as("after the end: the finished task, as the only event")
                    .containsExactly(TaskState.TASK_STATE_COMPLETED);
            guarded.add(late.taskId());
            assertThat(guarded).as("eight at once, a plain one and a late one").hasSize(1);
            assertThat(agent.starts).hasValue(1);

            Heard firstPlain = sdk.plain("wren-street", message("plain-1", "lunch for 12"));
            assertThat(firstPlain.ended()).as("a plain send opens a task and waits for its end")
                    .containsExactly(TaskState.TASK_STATE_COMPLETED);
            assertThat(sdk.plain("wren-street", message("plain-1", "lunch for 12")).taskId())
                    .as("and the same plain send again is the same task").isEqualTo(firstPlain.taskId());
            assertThat(agent.starts).hasValue(2);

            agent.mayFinish = new CountDownLatch(1);
            MessageSendParams atOnce = configured(message("plain-2", "lunch for 8"), true, null);
            Heard early = sdk.plain("wren-street", atOnce);
            assertThat(early.ended()).as("returnImmediately: the task as it is, right after admission").singleElement()
                    .matches(state -> !state.isFinal());
            assertThat(sdk.plain("wren-street", atOnce).taskId()).as("asked again, the same task")
                    .isEqualTo(early.taskId());
            agent.mayFinish.countDown();
            Heard waited = sdk.plain("wren-street", configured(message("plain-2", "lunch for 8"), false, 0));
            assertThat(waited.ended()).containsExactly(TaskState.TASK_STATE_COMPLETED);
            assertThat(waited.taskId()).isEqualTo(early.taskId());
            assertThat(agent.starts).hasValue(3);
            assertThat(sdk.plain("wren-street", configured(message("plain-2", "lunch for 8"), false, 0)).history())
                    .as("historyLength 0, on the repeat's read too").isEmpty();
            assertThat(sdk.plain("wren-street", message("plain-2", "lunch for 8")).history()).as("no limit")
                    .isNotEmpty();
            Heard streamedRepeat = sdk.stream("wren-street", configured(message("plain-2", "lunch for 8"), false, 0));
            streamedRepeat.ended();
            assertThat(streamedRepeat.history()).as("historyLength 0 on a streamed repeat").isEmpty();

            Heard other = sdk.stream("wren-street", message("order-1", "lunch for 50"));
            assertThat(other.refusal()).as("an id can't smuggle in another order")
                    .isInstanceOf(InvalidParamsError.class);
            agent.mayFinish = new CountDownLatch(1);
            Heard running = sdk.stream("wren-street", message("order-2", "lunch for 20"));
            MessageSendParams more = MessageSendParams.builder().message(Message.builder(
                    message("order-3", "and 5 more").message()).taskId(running.taskId()).build()).build();
            assertThat(sdk.stream("wren-street", more).refusal()).as("no second start for a task that runs")
                    .isInstanceOf(UnsupportedOperationError.class);
            agent.mayFinish.countDown();
            assertThat(running.ended()).last().isEqualTo(TaskState.TASK_STATE_COMPLETED);
            assertThat(agent.starts).as("plain-1, plain-2 and order-2, nothing for the continuation").hasValue(4);

            Heard neighbour = sdk.stream("marsh-lane", order);
            neighbour.ended();
            assertThat(neighbour.taskId()).as("another caller's ids are its own").isNotIn(guarded);
        }
    }
}
