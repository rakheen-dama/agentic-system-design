package com.agenticsystemdesign.a2a.desk.partner;

import com.agenticsystemdesign.a2a.run.Run;
import java.net.ConnectException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.a2aproject.sdk.client.Client;
import org.a2aproject.sdk.client.ClientEvent;
import org.a2aproject.sdk.client.MessageEvent;
import org.a2aproject.sdk.client.TaskEvent;
import org.a2aproject.sdk.client.TaskUpdateEvent;
import org.a2aproject.sdk.client.config.ClientConfig;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransport;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfigBuilder;
import org.a2aproject.sdk.client.transport.spi.interceptors.ClientCallContext;
import org.a2aproject.sdk.jsonrpc.common.json.JsonProcessingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.spec.A2AClientHTTPError;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentExtension;
import org.a2aproject.sdk.spec.CancelTaskParams;
import org.a2aproject.sdk.spec.InternalError;
import org.a2aproject.sdk.spec.InvalidParamsError;
import org.a2aproject.sdk.spec.InvalidRequestError;
import org.a2aproject.sdk.spec.JSONParseError;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskIdParams;
import org.a2aproject.sdk.spec.TaskNotCancelableError;
import org.a2aproject.sdk.spec.TaskQueryParams;
import org.a2aproject.sdk.spec.TextPart;
import org.a2aproject.sdk.spec.UnsupportedOperationError;

/** A partner over the A2A SDK's client. The only class that knows how the SDK reports things. */
final class A2aPartner implements Partner {

    /** Not in the specification: an extension of the caterer's own, see its card. */
    static final String MESSAGE_ID_ONCE = "https://copperpan.example/a2a/message-id-once/v1";

    private static final String TOKEN_IN_ID = "its task's id has our token in it";
    private static final Object END = new Object();

    private final String name;
    private final AgentCard card;
    private final A2AHttpClient http;
    private final String token;
    private final ClientCallContext credentials;
    private final Duration callLimit;
    private final Run run;
    private final long deadline;
    private Drop drop;

    /**
     * @param card      with one address in it, the one that was checked: the token goes there
     * @param callLimit for a plain call; the SDK's client sets none, and a silent partner would hold us for ever
     * @param limit     for the whole order; a stream is followed no longer than that
     */
    A2aPartner(String name, AgentCard card, A2AHttpClient http, String token, Duration callLimit, Run run,
               Duration limit, Drop drop) {
        this.name = name;
        this.card = card;
        this.http = http;
        this.token = token;
        this.credentials = new ClientCallContext(Map.of(),
                Map.of("Authorization", "Bearer " + token, "A2A-Extensions", MESSAGE_ID_ONCE));
        this.callLimit = callLimit;
        this.run = run;
        this.deadline = System.nanoTime() + limit.toNanos();
        this.drop = drop;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean recognisesRepeats() {
        List<AgentExtension> extensions = card.capabilities().extensions();
        return extensions != null && extensions.stream().anyMatch(e -> MESSAGE_ID_ONCE.equals(e.uri()));
    }

    @Override
    public Duration timeLeft() {
        return Duration.ofNanos(deadline - System.nanoTime());
    }

    // ── Streams ──────────────────────────────────────────────────────

    private interface StreamCall {
        void open(Client client, List<BiConsumer<ClientEvent, AgentCard>> events, Consumer<Throwable> end);
    }

    @Override
    public Reply send(Message order) {
        return withoutOurToken(
                follow((client, events, end) -> client.sendMessage(order, events, end, credentials), false));
    }

    @Override
    public Reply subscribe(String taskId) {
        return withoutOurToken(follow((client, events, end) ->
                client.subscribeToTask(new TaskIdParams(taskId), events, end, credentials), true));
    }

    /** Reads events until the task is over or asks, the stream ends, or the order's time is up. Then it hangs up. */
    private Reply follow(StreamCall call, boolean taskIsKnown) {
        BlockingQueue<Object> heard = new LinkedBlockingQueue<>();
        int untilTheLineBreaks = drop.events;
        drop = Drop.NEVER;
        Task last = null;
        Client client = client();
        try {
            try {
                call.open(client, List.of((event, from) -> heard.add(event)), e -> heard.add(e == null ? END : e));
            } catch (RuntimeException e) { // the SDK throws some errors and reports the others
                heard.add(e);
            }
            while (true) {
                Object next = heard.poll(timeLeft().toNanos(), TimeUnit.NANOSECONDS);
                if (next == null || !timeLeft().isPositive()) { // a partner that keeps talking doesn't keep us
                    return new Reply.Lost("no end in time", last);
                }
                if (next == END) {
                    return last == null ? new Reply.Lost("the stream ended without a word", null)
                            : new Reply.Seen(last);
                }
                if (next instanceof Throwable error) {
                    return last == null ? reply(error, taskIsKnown) : new Reply.Lost(shortly(error), last);
                }
                if (untilTheLineBreaks-- == 0) {
                    return new Reply.Lost("connection reset (injected)", last);
                }
                if (next instanceof MessageEvent event) {
                    String why = "it sent a message instead of a task: " + text(event.getMessage());
                    return last == null ? new Reply.Failed(why) : new Reply.Lost(why, last);
                }
                last = seen(next instanceof TaskEvent event ? event.getTask() : ((TaskUpdateEvent) next).getTask());
                if (last != null && (last.status().state().isFinal() || last.status().state().isInterrupted())) {
                    return new Reply.Seen(last);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Reply.Lost("interrupted", last);
        } finally {
            client.close(); // closes the connection of a stream that is still open
        }
    }

    /** A task without an id is no use to follow: it counts as not seen. */
    private Task seen(Task task) {
        run.record("EVENT", Map.of("state", state(task)));
        return task.id() == null || task.id().isBlank() ? null : task;
    }

    static String state(Task task) {
        return task.status().state().name().replace("TASK_STATE_", "");
    }

    // ── Plain calls ──────────────────────────────────────────────────

    @Override
    public Reply get(String taskId) {
        return withoutOurToken(plain(client -> client.getTask(new TaskQueryParams(taskId), credentials)));
    }

    @Override
    public Reply cancel(String taskId) {
        return withoutOurToken(plain(client -> client.cancelTask(new CancelTaskParams(taskId), credentials)));
    }

    private Reply plain(Function<Client, Task> call) {
        try {
            return new Reply.Seen(within(callLimit, () -> call.apply(client())));
        } catch (TimeoutException e) {
            return new Reply.Lost("silent for " + callLimit.toSeconds() + " s", null);
        } catch (ExecutionException e) {
            return reply(e.getCause(), true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Reply.Lost("interrupted", null);
        }
    }

    /** Runs a call that has no time limit of its own on another thread, and gives it up after {@code limit}. */
    static <T> T within(Duration limit, Callable<T> call)
            throws TimeoutException, ExecutionException, InterruptedException {
        FutureTask<T> answer = new FutureTask<>(call);
        Thread.ofVirtual().start(answer);
        try {
            return answer.get(limit.toNanos(), TimeUnit.NANOSECONDS);
        } finally {
            answer.cancel(true); // no effect when it has answered
        }
    }

    private Client client() {
        return Client.builder(card)
                .withTransport(JSONRPCTransport.class, new JSONRPCTransportConfigBuilder().httpClient(http))
                .clientConfig(new ClientConfig.Builder().setStreaming(true).build()).build();
    }

    // ── What an error means ──────────────────────────────────────────

    /**
     * No JSON-RPC error proves that nothing was started. The SDK's client throws the same classes when it can't decode
     * a <em>good</em> answer: a task without a status is an InvalidParamsError, exactly like a real refusal.
     *
     * @param taskIsKnown whether the call was about a task, so that "unsupported" means "it is over"
     */
    private Reply reply(Throwable error, boolean taskIsKnown) {
        for (Throwable e = error; e != null; e = e.getCause()) {
            Reply reply = switch (e) {
                case ConnectException _ -> new Reply.NoConnection();
                case A2AClientHTTPError http when http.getCode() == 401 || http.getCode() == 403 ->
                        new Reply.Refused("HTTP " + http.getCode());
                case UnsupportedOperationError _ when taskIsKnown -> new Reply.Finished();
                case TaskNotCancelableError _ when taskIsKnown -> new Reply.Finished();
                case InternalError _, InvalidParamsError _, InvalidRequestError _, JSONParseError _ ->
                        new Reply.Lost(shortly(e), null);
                case A2AError _ -> new Reply.Failed(shortly(e));
                default -> null; // look at its cause
            };
            if (reply != null) {
                return reply;
            }
        }
        return new Reply.Lost(shortly(error), null);
    }

    private static String shortly(Throwable e) {
        if (e instanceof IllegalArgumentException) { // the HTTP client quotes the header it refuses, our token in it
            return "the request can't be sent: does our token hold a character that a header can't?";
        }
        return e.getClass().getSimpleName() + ": " + e.getMessage();
    }

    // ── What may leave this class ────────────────────────────────────

    /**
     * Every reply passes here, with the partner's words in it still as they came. A partner can repeat what we sent, in
     * an error, a message or any field of its task, and all of that can reach the customer and the trace.
     */
    private Reply withoutOurToken(Reply reply) {
        return switch (reply) {
            case Reply.Seen(Task task) when hasOurTokenAsId(task) -> new Reply.Failed(TOKEN_IN_ID);
            case Reply.Lost(String _, Task last) when hasOurTokenAsId(last) -> new Reply.Failed(TOKEN_IN_ID);
            case Reply.Seen(Task task) -> masked(task) instanceof Task masked ? new Reply.Seen(masked)
                    : new Reply.Lost("no task that can be read", null);
            case Reply.Lost(String why, Task last) -> new Reply.Lost(PartnerText.shown(why, token), masked(last));
            case Reply.Failed(String why) -> new Reply.Failed(PartnerText.shown(why, token));
            default -> reply; // none of the partner's words are in these
        };
    }

    /** Such an id can't be shown, and masked it would name no task of theirs: we can't ask about that task. */
    private boolean hasOurTokenAsId(Task task) {
        return task != null && task.id() != null && task.id().contains(token);
    }

    /** The task, with [token] wherever our token was; null if there is none, or none that can be read then. */
    private Task masked(Task task) {
        try {
            Object theirs = JsonUtil.fromJson(JsonUtil.toJson(task), Object.class);
            Object fit = masked(theirs, false);
            return fit == null || fit.equals(theirs) ? task : JsonUtil.fromJson(JsonUtil.toJson(fit), Task.class);
        } catch (JsonProcessingException | RuntimeException e) {
            return null;
        }
    }

    /** @param theirNames whether the partner chose the names of the fields here, as in data and metadata */
    private Object masked(Object json, boolean theirNames) {
        return switch (json) {
            case String text -> text.replace(token, PartnerText.TOKEN);
            case List<?> list -> list.stream().map(one -> masked(one, theirNames)).toList();
            case Map<?, ?> fields -> {
                Map<Object, Object> fit = new LinkedHashMap<>();
                fields.forEach((name, value) -> fit.put(theirNames ? masked(name, true) : name,
                        masked(value, theirNames || name.equals("data") || name.equals("metadata"))));
                yield fit;
            }
            case null, default -> json;
        };
    }

    /** The text of a partner's message, fit to show. */
    static String words(Message message) {
        return PartnerText.shown(text(message));
    }

    private static String text(Message message) {
        return message == null ? "" : message.parts().stream().filter(TextPart.class::isInstance)
                .map(part -> ((TextPart) part).text()).collect(Collectors.joining(" "));
    }
}
