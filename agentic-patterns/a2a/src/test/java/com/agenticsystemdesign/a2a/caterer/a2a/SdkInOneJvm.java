package com.agenticsystemdesign.a2a.caterer.a2a;

import com.agenticsystemdesign.a2a.caterer.task.SendOnce;
import com.agenticsystemdesign.a2a.caterer.task.TaskBook;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendMessageRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageResponse;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.auth.AuthenticatedUser;
import org.a2aproject.sdk.server.events.MainEventBus;
import org.a2aproject.sdk.server.events.QueueManager;
import org.a2aproject.sdk.server.tasks.TaskStore;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.a2aproject.sdk.transport.jsonrpc.handler.JSONRPCHandler;

/** The kitchen's A2A parts without Spring and without HTTP, wired as {@link A2aConfig} does it, around any agent. */
public final class SdkInOneJvm implements AutoCloseable {

    /** The SDK's own handler, which knows nothing about repeated messages. */
    public final JSONRPCHandler stock;
    public final SendOnce once;
    public final TaskBook book;
    private final ExecutorService threads;

    public SdkInOneJvm(AgentExecutor agent) {
        this(agent, new TaskBook(), book -> book);
    }

    /** @param inFront what the SDK's handler gets to see instead of the book */
    public SdkInOneJvm(AgentExecutor agent, TaskBook book, UnaryOperator<TaskStore> inFront) {
        this.book = book;
        A2aConfig config = new A2aConfig();
        MainEventBus bus = config.eventBus();
        QueueManager queues = config.queues(book, bus);
        threads = config.a2aThreads();
        stock = A2aConfig.handler(CatererCard.at("http://127.0.0.1:1/a2a"), agent, inFront.apply(book), book, queues,
                config.events(bus, book, queues), threads);
        once = config.sendOnce(stock, book);
    }

    public static ServerCallContext as(String caller) {
        return new ServerCallContext(new AuthenticatedUser(caller),
                new HashMap<>(Map.of(ServerCallContext.TRANSPORT_KEY, TransportProtocol.JSONRPC)), Set.of(), "1.0");
    }

    public static MessageSendParams message(String messageId, String text) {
        return message(messageId, text, Message.Role.ROLE_USER);
    }

    public static MessageSendParams message(String messageId, String text, Message.Role role) {
        return MessageSendParams.builder().message(Message.builder().role(role).messageId(messageId)
                .parts(List.of(new DataPart(Map.of("text", text), null, "application/json"))).build()).build();
    }

    public Heard stream(String caller, MessageSendParams params) {
        return hear(() -> once.stream(new SendStreamingMessageRequest("1", params), as(caller)));
    }

    /** What a plain send came to, in the same shape. */
    public Heard plain(String caller, MessageSendParams params) {
        Heard heard = new Heard();
        try {
            var response = once.send(new SendMessageRequest("1", params), as(caller));
            if (response.getResult() instanceof Task task) {
                heard.history = task.history();
            }
            heard.add(response.getError() != null ? new SendStreamingMessageResponse("1", response.getError())
                    : new SendStreamingMessageResponse("1", (Task) response.getResult()));
        } catch (A2AError e) {
            heard.add(new SendStreamingMessageResponse("1", e));
        }
        heard.onComplete();
        return heard;
    }

    public static Heard hear(Supplier<Flow.Publisher<SendStreamingMessageResponse>> call) {
        Heard heard = new Heard();
        try {
            call.get().subscribe(heard);
        } catch (A2AError e) { // the SDK throws some errors and streams the others
            heard.add(new SendStreamingMessageResponse("1", e));
            heard.onComplete();
        }
        return heard;
    }

    @Override
    public void close() {
        threads.shutdownNow();
    }

    /** Everything one stream said. */
    public static final class Heard implements Flow.Subscriber<SendStreamingMessageResponse> {

        private final CompletableFuture<String> taskId = new CompletableFuture<>();
        private final CompletableFuture<A2AError> refusal = new CompletableFuture<>();
        private final List<TaskState> states = new CopyOnWriteArrayList<>();
        private final CompletableFuture<List<TaskState>> end = new CompletableFuture<>();
        private final CompletableFuture<Void> lastState = new CompletableFuture<>();
        private volatile List<Message> history = List.of();

        /** The task's history as a plain send returned it, or as the first event of a stream carried it. */
        public List<Message> history() {
            return history;
        }

        /** The task's id, as soon as it is known; it fails the test when the stream ends without one. */
        public String taskId() {
            return taskId.orTimeout(30, TimeUnit.SECONDS).join();
        }

        /** The error it ended with; it fails the test when the stream ends without one. */
        public A2AError refusal() {
            return refusal.orTimeout(30, TimeUnit.SECONDS).join();
        }

        /** Whether it ended with an error; to be asked after {@link #ended}. */
        public boolean wasRefused() {
            return !refusal.isCompletedExceptionally();
        }

        /** The states it went through, once the stream has ended; it fails the test when the stream doesn't end. */
        public List<TaskState> ended() {
            return end.orTimeout(30, TimeUnit.SECONDS).join();
        }

        /** Whether it is still open after {@code millis}. */
        public boolean openAfter(long millis) throws InterruptedException {
            try {
                end.get(millis, TimeUnit.MILLISECONDS);
                return false;
            } catch (TimeoutException e) {
                return true;
            } catch (ExecutionException e) {
                throw new IllegalStateException(e);
            }
        }

        /** Waits until the task's last state has been handed out on this stream. */
        public void awaitLastState() {
            lastState.orTimeout(30, TimeUnit.SECONDS).join();
        }

        private void add(SendStreamingMessageResponse response) {
            if (response.getError() != null) {
                refusal.complete(response.getError());
                return;
            }
            switch (response.getResult()) {
                case Task task -> {
                    history = task.history();
                    saw(task.id(), task.status().state());
                }
                case TaskStatusUpdateEvent update -> saw(update.taskId(), update.status().state());
                case TaskArtifactUpdateEvent update -> taskId.complete(update.taskId());
                case Message message -> throw new IllegalStateException("a message instead of a task: " + message);
            }
        }

        private void saw(String id, TaskState state) {
            taskId.complete(id);
            states.add(state);
            if (state.isFinal()) {
                lastState.complete(null);
            }
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(SendStreamingMessageResponse response) {
            add(response);
        }

        @Override
        public void onError(Throwable error) {
            end.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            taskId.completeExceptionally(new IllegalStateException("the stream ended without a task"));
            refusal.completeExceptionally(new IllegalStateException("it wasn't refused: " + states));
            end.complete(List.copyOf(states));
        }
    }
}
