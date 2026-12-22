package com.agenticsystemdesign.a2a.caterer.a2a;

import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.as;
import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.hear;
import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.message;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.Heard;
import com.agenticsystemdesign.a2a.caterer.task.TaskBook;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SubscribeToTaskRequest;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskState;
import org.junit.jupiter.api.Test;

/** Sends that meet each other, and an event that falls between the SDK's look at a task and its subscription. */
class SendOnceRaceTest {

    @Test
    void sixSendsAtOnceAreOneTaskAndOneStartAndEveryStreamEnds() throws Exception {
        Map<String, Integer> starts = new ConcurrentHashMap<>();
        AgentExecutor agent = (context, out) -> {
            starts.merge(context.getMessage().messageId(), 1, Integer::sum);
            out.submit();
            out.startWork();
            out.complete();
        };
        try (SdkInOneJvm sdk = new SdkInOneJvm(agent);
             ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> rounds = new ArrayList<>();
            for (int round = 0; round < 300; round++) { // side by side: each has a message id of its own
                String id = "order-" + round;
                Random random = new Random(round);
                rounds.add(threads.submit(() -> {
                    sixSendsAtOnce(sdk, threads, id, random);
                    assertThat(starts.get(id)).as("starts of " + id).isEqualTo(1);
                    return null;
                }));
            }
            for (Future<?> round : rounds) {
                round.get();
            }
        }
    }

    private static void sixSendsAtOnce(SdkInOneJvm sdk, ExecutorService threads, String id, Random random)
            throws Exception {
        boolean someAreWrong = random.nextInt(3) == 0;
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Heard>> right = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            boolean wrong = someAreWrong && i < 2;
            Future<Heard> send = threads.submit(() -> {
                go.await(60, TimeUnit.SECONDS);
                var order = message(id, "lunch", wrong ? Message.Role.ROLE_AGENT : Message.Role.ROLE_USER);
                return sdk.stream("wren-street", order);
            });
            if (!wrong) {
                right.add(send);
            }
        }
        go.countDown();
        Set<String> tasks = new HashSet<>();
        for (Future<Heard> send : right) {
            List<TaskState> states = send.get().ended();
            if (send.get().wasRefused()) {
                assertThat(someAreWrong).as("it met a refused first send: \"send it again\"").isTrue();
            } else {
                assertThat(states).as(id).last().isEqualTo(TaskState.TASK_STATE_COMPLETED);
                tasks.add(send.get().taskId());
            }
        }
        tasks.add(sdk.stream("wren-street", message(id, "lunch")).taskId());
        assertThat(tasks).as(id).hasSize(1);
    }

    /**
     * The task finishes right after the SDK has read it as unfinished, and before it subscribes. The stock handler's
     * stream then stays open for ever, which is what our second look is for.
     */
    @Test
    void aTaskThatFinishesWhileWeSubscribeStillEndsTheStream() throws Exception {
        assertThat(finishingAfterRead(2, (sdk, task) -> sdk.stock.onSubscribeToTask(task, as("wren-street")))
                .openAfter(1_000)).as("the SDK alone: still open").isTrue();

        assertThat(finishingAfterRead(2, (sdk, task) -> sdk.once.subscribe(task, as("wren-street"))).ended())
                .containsExactly(TaskState.TASK_STATE_COMPLETED);
    }

    /** A repeated send reads the task several times. Whichever gap the end falls into, the hall hears of it. */
    @Test
    void aTaskThatFinishesAnywhereInARepeatedSendIsStillTheAnswer() {
        for (int read = 1; read <= 8; read++) { // more than there are: then it finishes after the call
            Heard repeat = finishingAfterRead(read, (sdk, task) -> sdk.once.stream(
                    new SendStreamingMessageRequest("2", message("order", "lunch")), as("wren-street")));
            assertThat(repeat.ended()).as("finished after read " + read).last()
                    .isEqualTo(TaskState.TASK_STATE_COMPLETED);
        }
    }

    private interface Call {
        Flow.Publisher<SendStreamingMessageResponse> on(SdkInOneJvm sdk, SubscribeToTaskRequest task);
    }

    private static Heard finishingAfterRead(int read, Call call) {
        CountDownLatch mayFinish = new CountDownLatch(1);
        AgentExecutor agent = (context, out) -> {
            out.submit();
            try {
                mayFinish.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                return;
            }
            out.complete();
        };
        Gate[] gate = new Gate[1];
        SdkInOneJvm sdk = new SdkInOneJvm(agent, new TaskBook(), book -> gate[0] = new Gate(book)); // left open: its stream may be, too
        Heard first = sdk.stream("wren-street", message("order", "lunch"));
        SubscribeToTaskRequest task = new SubscribeToTaskRequest("2", new TaskIdParams(first.taskId()));
        gate[0].afterRead(read, () -> {
            mayFinish.countDown();
            first.awaitLastState();
        });
        Heard heard = hear(() -> call.on(sdk, task));
        mayFinish.countDown();
        return heard;
    }
}
