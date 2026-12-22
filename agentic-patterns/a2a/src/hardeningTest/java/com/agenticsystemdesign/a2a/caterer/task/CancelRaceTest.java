package com.agenticsystemdesign.a2a.caterer.task;

import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.as;
import static com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.message;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.TwoHouses;
import com.agenticsystemdesign.a2a.caterer.CatererHouse;
import com.agenticsystemdesign.a2a.caterer.a2a.Gate;
import com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm;
import com.agenticsystemdesign.a2a.caterer.a2a.SdkInOneJvm.Heard;
import com.agenticsystemdesign.a2a.caterer.kitchen.Kitchen;
import com.agenticsystemdesign.a2a.caterer.kitchen.MenuOrder;
import com.agenticsystemdesign.a2a.caterer.kitchen.MenuPlanner;
import com.agenticsystemdesign.a2a.gateway.ModelException;
import com.agenticsystemdesign.a2a.gateway.ModelGateway;
import com.agenticsystemdesign.a2a.gateway.Price;
import com.agenticsystemdesign.a2a.gateway.Retry;
import com.agenticsystemdesign.a2a.gateway.ScriptedModel;
import com.agenticsystemdesign.a2a.run.Runs;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.a2aproject.sdk.jsonrpc.common.wrappers.CancelTaskRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.CancelTaskResponse;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.events.EventQueue;
import org.a2aproject.sdk.server.events.EventQueueItem;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskNotCancelableError;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.junit.jupiter.api.Test;

/** A cancel meets the end of the work: whoever is first decides, and there is a hold exactly when it's completed. */
class CancelRaceTest {

    private static final CatererHouse.Settings SETTINGS = new CatererHouse.Settings("", LocalDate.parse("2027-01-04"),
            Duration.ZERO, Map.of(), "");

    /** Stops the worker when it has won and is about to write into the diary. */
    private static final class GatedKitchen extends Kitchen {
        private volatile CountDownLatch holding = new CountDownLatch(1);
        private volatile CountDownLatch mayHold = new CountDownLatch(0);

        private final AtomicInteger courses = new AtomicInteger();
        private final CompletableFuture<Thread> planned = new CompletableFuture<>();
        private volatile CountDownLatch mayDecide = new CountDownLatch(0);
        private volatile boolean untilInterrupted;
        private final CountDownLatch atTheInterruptWait = new CountDownLatch(1);

        private GatedKitchen() {
            super(SETTINGS);
        }

        /** After the last course: the worker has nothing left to do that an interrupt could stop. */
        @Override
        public MenuPlanner.Choice checkStock(MenuPlanner.Choice choice, LocalDate date) throws InterruptedException {
            MenuPlanner.Choice checked = super.checkStock(choice, date);
            if (untilInterrupted) {
                atTheInterruptWait.countDown();
            }
            long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (untilInterrupted && !Thread.currentThread().isInterrupted() && System.nanoTime() < giveUp) {
                Thread.onSpinWait(); // and returns with the flag set: the next thing the worker does is an emit
            }
            if (courses.incrementAndGet() == 3) {
                planned.complete(Thread.currentThread());
                waitFor(mayDecide);
            }
            return checked;
        }

        /** Deaf to interrupts: these gates must not stop a worker that only its own decision may stop. */
        private static void waitFor(CountDownLatch gate) {
            long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (gate.getCount() > 0 && System.nanoTime() < giveUp) {
                LockSupport.parkNanos(1_000_000);
            }
        }

        @Override
        public String hold(String taskId, String caller, MenuOrder order) {
            holding.countDown();
            waitFor(mayHold);
            return super.hold(taskId, caller, order);
        }
    }

    private final ScriptedModel model = new ScriptedModel().respondWith(TwoHouses::asTheLiveModelDid);
    private final GatedKitchen kitchen = new GatedKitchen();
    private final TaskBook book = new TaskBook();
    /** The checkpoint of the gate test: the executor's own look at the book, from the cancel. */
    private volatile CountDownLatch executorLooked = new CountDownLatch(0);
    private final TaskBook executorsBook = new TaskBook() {
        @Override
        public Task get(String taskId) {
            Task task = book.get(taskId);
            executorLooked.countDown();
            return task;
        }
    };
    private final MenuExecutor agent = new MenuExecutor(SETTINGS, new MenuPlanner(new ModelGateway(model,
            new Price(0.1, 0.5, 0.01), 8_192, new Retry(1, Duration.ZERO, Duration.ZERO)), TwoHouses.JSON), kitchen,
            new Runs(0.02, 8), executorsBook);

    @Test
    void theCancelWins() throws Exception {
        CountDownLatch planning = new CountDownLatch(1);
        CompletableFuture<Boolean> interrupted = new CompletableFuture<>();
        model.enqueue(request -> {
            planning.countDown();
            try {
                new CountDownLatch(1).await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interrupted.complete(true);
                Thread.currentThread().interrupt();
            }
            throw new ModelException(ModelException.Kind.CANCELLED, "interrupted", null);
        });
        try (SdkInOneJvm sdk = new SdkInOneJvm(agent, book, tasks -> tasks)) {
            Heard order = sdk.stream("wren-street", lunch("order"));
            assertThat(planning.await(60, TimeUnit.SECONDS)).isTrue();

            assertThat(cancel(sdk, order).getResult().status().state()).isEqualTo(TaskState.TASK_STATE_CANCELED);

            assertThat(interrupted.get(30, TimeUnit.SECONDS)).as("the work itself stopped").isTrue();
            assertThat(order.ended()).last().isEqualTo(TaskState.TASK_STATE_CANCELED);
            assertThat(model.received()).hasSize(1);
            assertThat(kitchen.diary()).isEmpty();
        }
    }

    /** The interrupt comes too late to stop anything. What stops the worker is that the decision has been taken. */
    @Test
    void theCancelWinsAgainstAWorkerThatHasPlannedEverything() throws Exception {
        kitchen.mayDecide = new CountDownLatch(1);
        try (SdkInOneJvm sdk = new SdkInOneJvm(agent, book, tasks -> tasks)) {
            Heard order = sdk.stream("wren-street", lunch("order"));
            Thread worker = kitchen.planned.get(30, TimeUnit.SECONDS);

            assertThat(cancel(sdk, order).getResult().status().state()).isEqualTo(TaskState.TASK_STATE_CANCELED);
            kitchen.mayDecide.countDown();

            assertThat(worker.join(Duration.ofSeconds(30))).isTrue();
            assertThat(model.received()).hasSize(3);
            assertThat(kitchen.diary()).isEmpty();
            assertThat(order.ended()).last().isEqualTo(TaskState.TASK_STATE_CANCELED);
        }
    }

    /**
     * Found in a loop of the race below (2 of 30 runs): the cancel's interrupt reached the worker inside an emit. The
     * SDK's queue refuses an interrupted thread; the exception escaped, and the SDK failed the task while the cancel was
     * cancelling it. A worker that has lost may be interrupted anywhere, and it ends without a word.
     */
    @Test
    void aWorkerInterruptedInTheMiddleOfAnEmitEndsWithoutAWord() throws Exception {
        kitchen.untilInterrupted = true;
        List<Object> said = new CopyOnWriteArrayList<>();
        AtomicBoolean refusedAnInterruptedEmit = new AtomicBoolean();
        EventQueue queue = new EventQueue() { // like the SDK's: an interrupted thread can't enqueue
            @Override
            public void enqueueItem(EventQueueItem item) {
                if (Thread.currentThread().isInterrupted()) {
                    refusedAnInterruptedEmit.set(true);
                    throw new EnqueueInterruptedException(new InterruptedException());
                }
                said.add(item.getEvent());
            }

            @Override
            public void awaitQueuePollerStart() { }

            @Override
            public void signalQueuePollerStarted() { }

            @Override
            public EventQueue tap() {
                return this;
            }

            @Override
            public EventQueueItem dequeueEventItem(int waitMilliSeconds) {
                return null;
            }

            @Override
            public int size() {
                return said.size();
            }

            @Override
            public void close() { }

            @Override
            public void close(boolean immediate) { }

            @Override
            public void close(boolean immediate, boolean notifyParent) { }
        };
        RequestContext context = new RequestContext.Builder().setParams(lunch("order")).setTaskId("t")
                .setContextId("c").setServerCallContext(as("wren-street")).build();
        CompletableFuture<Throwable> worker = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                agent.execute(context, new AgentEmitter(context, queue));
                worker.complete(null);
            } catch (Throwable escaped) {
                worker.complete(escaped);
            }
        });
        assertThat(kitchen.atTheInterruptWait.await(60, TimeUnit.SECONDS)).as("planned, and about to emit").isTrue();

        agent.cancel(context, new AgentEmitter(context, queue));

        assertThat(worker.get(60, TimeUnit.SECONDS)).as("what escaped from the worker").isNull();
        assertThat(refusedAnInterruptedEmit).as("the emit met the interrupt, as in the race").isTrue();
        assertThat(said).last().as("the last word is the cancel's").isInstanceOfSatisfying(TaskStatusUpdateEvent.class,
                update -> assertThat(update.status().state()).isEqualTo(TaskState.TASK_STATE_CANCELED));
        assertThat(kitchen.diary()).isEmpty();
    }

    @Test
    void theFinishWins() throws Exception {
        kitchen.mayHold = new CountDownLatch(1);
        try (SdkInOneJvm sdk = new SdkInOneJvm(agent, book, tasks -> tasks)) {
            Heard order = sdk.stream("wren-street", lunch("order"));
            assertThat(kitchen.holding.await(60, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<CancelTaskResponse> cancel = CompletableFuture.supplyAsync(() -> cancel(sdk, order));
            kitchen.mayHold.countDown();

            assertThat(cancel.get(30, TimeUnit.SECONDS).getError()).isInstanceOf(TaskNotCancelableError.class);
            assertThat(order.ended()).last().isEqualTo(TaskState.TASK_STATE_COMPLETED);
            assertThat(kitchen.diary()).hasSize(1);
        }
    }

    /**
     * Without the executor's second look, the SDK waits for ever for a last event that has already been handed out. The
     * cancel then never answers, and this test fails after 30 s instead of blocking.
     */
    @Test
    void aCancelIsAnsweredWhereverTheEndFallsIntoIt() throws Exception {
        for (int read = 1; read <= 6; read++) { // more than there are: then it ends after the SDK's last look
            CountDownLatch mayHold = new CountDownLatch(1);
            kitchen.mayHold = mayHold;
            kitchen.holding = new CountDownLatch(1);
            Gate[] gate = new Gate[1];
            SdkInOneJvm sdk = new SdkInOneJvm(agent, book, tasks -> gate[0] = new Gate(tasks));
            Heard order = sdk.stream("wren-street", lunch("order-" + read));
            assertThat(kitchen.holding.await(60, TimeUnit.SECONDS)).isTrue(); // the worker has won: cancels come too late

            int after = read;
            CountDownLatch reached = new CountDownLatch(1);
            executorLooked = reached; // or the end comes after the SDK's last read: then the executor looks
            CompletableFuture<CancelTaskResponse> cancel = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                gate[0].afterRead(after, () -> {
                    mayHold.countDown();
                    order.awaitLastState();
                    reached.countDown();
                });
                cancel.complete(cancel(sdk, order));
            });
            assertThat(reached.await(60, TimeUnit.SECONDS)).as("a checkpoint for read " + read).isTrue();
            mayHold.countDown();

            assertThat(cancel.get(30, TimeUnit.SECONDS).getError()).as("the end came after read " + read)
                    .isInstanceOf(TaskNotCancelableError.class);
            assertThat(order.ended()).last().isEqualTo(TaskState.TASK_STATE_COMPLETED);
            assertThat(book.get(order.taskId()).status().state()).isEqualTo(TaskState.TASK_STATE_COMPLETED);
        }
        assertThat(kitchen.diary()).hasSize(6);
    }

    @Test
    void whateverTheOrderAHoldMeansCompleted() throws Exception {
        try (SdkInOneJvm sdk = new SdkInOneJvm(agent, book, tasks -> tasks);
             ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<TaskState>> rounds = new ArrayList<>();
            for (int round = 0; round < 200; round++) {
                int seed = round;
                rounds.add(threads.submit(() -> {
                    Heard order = sdk.stream("wren-street", lunch("order-" + seed));
                    String taskId = order.taskId();
                    LockSupport.parkNanos(new Random(seed).nextInt(2_000_000));
                    cancel(sdk, order);
                    TaskState state = order.ended().getLast();
                    assertThat(kitchen.diary().stream().filter(hold -> hold.taskId().equals(taskId)).count())
                            .as("holds of a task that ended " + state)
                            .isEqualTo(state == TaskState.TASK_STATE_COMPLETED ? 1 : 0);
                    return state;
                }));
            }
            int cancelled = 0;
            for (Future<TaskState> round : rounds) {
                TaskState state = round.get(60, TimeUnit.SECONDS);
                assertThat(state).isIn(TaskState.TASK_STATE_COMPLETED, TaskState.TASK_STATE_CANCELED);
                cancelled += state == TaskState.TASK_STATE_CANCELED ? 1 : 0;
            }
            System.out.println("CancelRaceTest: " + cancelled + " of 200 cancelled"); // timing decides it: not asserted
        }
    }

    private static CancelTaskResponse cancel(SdkInOneJvm sdk, Heard order) {
        return sdk.stock.onCancelTask(new CancelTaskRequest("2", new CancelTaskParams(order.taskId())),
                as("wren-street"));
    }

    private static MessageSendParams lunch(String messageId) {
        Message message = Message.builder(message(messageId, "").message()).parts(List.of(new DataPart(
                Map.of("date", "2027-03-19", "guests", 25.0, "vegans", 4.0, "noNuts", false), null,
                "application/json"))).build();
        return MessageSendParams.builder().message(message).build();
    }
}
