package com.agenticsystemdesign.a2a.caterer.a2a;

import com.agenticsystemdesign.a2a.caterer.task.SendOnce;
import com.google.gson.JsonSyntaxException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.a2aproject.sdk.grpc.utils.JSONRPCUtils;
import org.a2aproject.sdk.jsonrpc.common.json.IdJsonMappingException;
import org.a2aproject.sdk.jsonrpc.common.json.InvalidParamsJsonMappingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonMappingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonProcessingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.a2aproject.sdk.jsonrpc.common.json.MethodNotFoundJsonMappingException;
import org.a2aproject.sdk.jsonrpc.common.wrappers.A2AErrorResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.A2ARequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.A2AResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.CancelTaskRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetTaskRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SubscribeToTaskRequest;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.auth.AuthenticatedUser;
import org.a2aproject.sdk.server.util.sse.SseFormatter;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.InternalError;
import org.a2aproject.sdk.spec.InvalidParamsError;
import org.a2aproject.sdk.spec.InvalidRequestError;
import org.a2aproject.sdk.spec.JSONParseError;
import org.a2aproject.sdk.spec.MethodNotFoundError;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.a2aproject.sdk.spec.UnsupportedOperationError;
import org.a2aproject.sdk.transport.jsonrpc.handler.JSONRPCHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The kitchen's door: who is calling, what do they ask, and which part answers it. */
@RestController
class A2aEndpoint {

    private static final Logger LOG = LoggerFactory.getLogger(A2aEndpoint.class);

    private final AgentCard card;
    private final Callers callers;
    private final SendOnce sends;
    private final JSONRPCHandler sdk;

    A2aEndpoint(AgentCard card, Callers callers, SendOnce sends, JSONRPCHandler sdk) {
        this.card = card;
        this.callers = callers;
        this.sends = sends;
        this.sdk = sdk;
    }

    @GetMapping(value = "/.well-known/agent-card.json", produces = MediaType.APPLICATION_JSON_VALUE)
    String card() throws JsonProcessingException {
        return JsonUtil.toJson(card); // the SDK's JSON, not Jackson's: these are protobuf-shaped
    }

    /** Nothing of the body is parsed before the caller is known, so a 401 proves that no order was taken. */
    @PostMapping(value = "/a2a", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> call(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                           @RequestHeader(value = "A2A-Version", required = false) String version,
                           @RequestBody String body) {
        return callers.identify(authorization).<ResponseEntity<?>>map(caller -> answer(caller, version, body))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer").build());
    }

    private ResponseEntity<?> answer(String caller, String version, String body) {
        ServerCallContext context = new ServerCallContext(new AuthenticatedUser(caller), new HashMap<>(
                Map.of(ServerCallContext.TRANSPORT_KEY, TransportProtocol.JSONRPC)), Set.of(), version);
        Object id = null;
        try {
            A2ARequest<?> request = JSONRPCUtils.parseRequestBody(body, "");
            id = request.getId();
            return switch (request) {
                case SendStreamingMessageRequest r -> SseRelay.relay(sends.stream(r, context), context);
                case SubscribeToTaskRequest r -> SseRelay.relay(sends.subscribe(r, context), context);
                case GetTaskRequest r -> json(sdk.onGetTask(r, context));
                case ListTasksRequest r -> json(sdk.onListTasks(r, context));
                case CancelTaskRequest r -> json(sdk.onCancelTask(r, context));
                // A plain SendMessage too: the guard is on the streamed send, and a second guard would be a second
                // place to get it wrong. The card says that we stream; the specification expects both (a known limit).
                default -> json(new A2AErrorResponse(id, new UnsupportedOperationError()));
            };
        } catch (A2AError e) {
            return json(new A2AErrorResponse(id, e));
        } catch (JsonProcessingException | JsonSyntaxException e) {
            return json(unreadable(e));
        } catch (RuntimeException e) {
            LOG.error("a request of {} failed", caller, e);
            return json(new A2AErrorResponse(id, new InternalError("internal error"))); // no details for outsiders
        }
    }

    /** JSON-RPC's own errors, sent with HTTP 200 like every other answer. */
    private static A2AErrorResponse unreadable(Exception e) {
        return switch (e) {
            case InvalidParamsJsonMappingException x ->
                    new A2AErrorResponse(x.getId(), new InvalidParamsError(x.getMessage()));
            case MethodNotFoundJsonMappingException x ->
                    new A2AErrorResponse(x.getId(), new MethodNotFoundError(null, x.getMessage(), null));
            case IdJsonMappingException x ->
                    new A2AErrorResponse(x.getId(), new InvalidRequestError(x.getMessage()));
            case JsonMappingException x -> new A2AErrorResponse(new InvalidRequestError(x.getMessage()));
            default -> new A2AErrorResponse(new JSONParseError());
        };
    }

    /** The SDK's serialiser for plain answers is private to its Quarkus class; an SSE event holds the same JSON. */
    private static ResponseEntity<String> json(A2AResponse<?> response) {
        String event = SseFormatter.formatResponseAsSSE(response, 0);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .body(event.substring("data: ".length(), event.lastIndexOf("\nid: ")));
    }
}
