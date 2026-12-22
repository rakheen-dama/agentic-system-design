package com.agenticsystemdesign.a2a.caterer.task;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import mutiny.zero.ZeroPublisher;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetTaskRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetTaskResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendMessageRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendMessageResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SubscribeToTaskRequest;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.spec.InternalError;
import org.a2aproject.sdk.spec.InvalidParamsError;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendConfiguration;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskArtifactUpdateEvent;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.a2aproject.sdk.spec.TaskStatusUpdateEvent;
import org.a2aproject.sdk.spec.UnsupportedOperationError;
import org.a2aproject.sdk.transport.jsonrpc.handler.JSONRPCHandler;

/**
 * One message id from one caller opens at most one task. The protocol only says that an agent <em>may</em> use the id
 * this way (3.3.1), and the SDK doesn't: its handler never looks at the id, and the same message twice is two tasks.
 */
public final class SendOnce {

    private static final long SECONDS_TO_OPEN = 5;

    private final JSONRPCHandler sdk;
    private final TaskBook book;

    public SendOnce(JSONRPCHandler sdk, TaskBook book) {
        this.sdk = sdk;
        this.book = book;
    }

    public Flow.Publisher<SendStreamingMessageResponse> stream(SendStreamingMessageRequest request,
                                                               ServerCallContext context) {
        Message message = request.getParams().message();
        if (message.taskId() != null && !message.taskId().isEmpty()) {
            // The SDK would run the agent a second time for a running task. Nothing here asks a question, so there is
            // nothing to continue: a new order is a new message.
            throw new UnsupportedOperationError(null, "this agent continues no task: send a new order", null);
        }
        TaskBook.Key key = new TaskBook.Key(context.getUser().getUsername(), message.messageId());
        TaskBook.Opening mine = new TaskBook.Opening(message.parts());
        TaskBook.Opening first = book.open(key, mine);
        if (first != null) {
            return again(request, first, context);
        }
        context.getState().put(TaskBook.OPENING, mine);
        try {
            return sdk.onMessageSendStream(request, context);
        } finally { // not a catch: the SDK returns most errors as a stream with one item, and throws only some
            book.release(key, mine);
        }
    }

    /** The same message again: its task as it is now, and what happens to it from here on. */
    private Flow.Publisher<SendStreamingMessageResponse> again(SendStreamingMessageRequest request,
                                                               TaskBook.Opening first, ServerCallContext context) {
        Task task = taskOf(first, request.getParams(), context);
        if (!task.status().state().isFinal()) {
            try {
                return subscribe(new SubscribeToTaskRequest(request.getId(), new TaskIdParams(task.id())), context);
            } catch (UnsupportedOperationError finishedMeanwhile) {
                task = read(task.id(), context);
            }
        }
        return ZeroPublisher.fromItems(new SendStreamingMessageResponse(request.getId(), task));
    }

    /**
     * The SDK reads the task and then subscribes. An event in between has been handed out before we are on the list, and
     * if it was the last one, nothing would ever close our stream. So look once more after subscribing: if the task
     * isn't finished now, its last event is still to come, and we are on the list.
     */
    public Flow.Publisher<SendStreamingMessageResponse> subscribe(SubscribeToTaskRequest request,
                                                                  ServerCallContext context) {
        Flow.Publisher<SendStreamingMessageResponse> events = sdk.onSubscribeToTask(request, context);
        Task now = read(request.getParams().id(), context);
        return now.status().state().isFinal()
                ? ZeroPublisher.fromItems(new SendStreamingMessageResponse(request.getId(), now)) : events;
    }

    /**
     * A plain send is the streamed one, read to its end, or with {@code returnImmediately} to its first event: one
     * admission for both, so one message id is one task.
     */
    public SendMessageResponse send(SendMessageRequest request, ServerCallContext context) {
        MessageSendConfiguration asked = request.getParams().configuration();
        boolean atOnce = asked != null && Boolean.TRUE.equals(asked.returnImmediately());
        CompletableFuture<SendStreamingMessageResponse> first = new CompletableFuture<>();
        CompletableFuture<SendStreamingMessageResponse> end = new CompletableFuture<>();
        stream(new SendStreamingMessageRequest(request.getId(), request.getParams()), context)
                .subscribe(eventsInto(first, end)); // the task goes on after an early answer (3.5.2)
        SendStreamingMessageResponse last = (atOnce ? first : end).orTimeout(10, TimeUnit.MINUTES).join();
        if (last == null) {
            return new SendMessageResponse(request.getId(), new InternalError("the send ended without a task"));
        }
        if (last.getError() != null) {
            return new SendMessageResponse(request.getId(), last.getError());
        }
        String taskId = switch (last.getResult()) {
            case Task task -> task.id();
            case TaskStatusUpdateEvent update -> update.taskId();
            case TaskArtifactUpdateEvent update -> update.taskId();
            case Message message -> message.taskId();
        };
        return new SendMessageResponse(request.getId(), read(taskId, history(request.getParams()), context));
    }

    private Task taskOf(TaskBook.Opening first, MessageSendParams params, ServerCallContext context) {
        if (!first.parts().equals(params.message().parts())) {
            throw new InvalidParamsError("this message id was used for a message with other parts");
        }
        try { // the task's id exists a moment before the task can be read
            return read(first.saved().get(SECONDS_TO_OPEN, TimeUnit.SECONDS), history(params), context);
        } catch (ExecutionException | TimeoutException e) {
            throw new InternalError("the first send of this message has no task; send it again");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InternalError("interrupted; send it again");
        }
    }

    private Task read(String taskId, ServerCallContext context) {
        return read(taskId, null, context);
    }

    /** @param historyLength as the caller asked for it, or null for all of it */
    private Task read(String taskId, Integer historyLength, ServerCallContext context) {
        GetTaskResponse response = sdk.onGetTask(new GetTaskRequest("read", new TaskQueryParams(taskId, historyLength)),
                context);
        if (response.getError() != null) {
            throw response.getError();
        }
        return response.getResult();
    }

    private static Integer history(MessageSendParams params) {
        return params.configuration() == null ? null : params.configuration().historyLength();
    }

    private static Flow.Subscriber<SendStreamingMessageResponse> eventsInto(
            CompletableFuture<SendStreamingMessageResponse> first, CompletableFuture<SendStreamingMessageResponse> end) {
        return new Flow.Subscriber<>() {
            private SendStreamingMessageResponse last;

            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(SendStreamingMessageResponse response) {
                first.complete(response);
                last = response;
            }

            @Override
            public void onError(Throwable error) {
                first.completeExceptionally(error);
                end.completeExceptionally(error);
            }

            @Override
            public void onComplete() {
                first.complete(last);
                end.complete(last);
            }
        };
    }
}
