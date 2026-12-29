package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException.Kind;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelReply;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingConfigDisabled;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlockParam;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.ConnectException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * Claude through the official Java SDK. Opt-in: created only with {@code agent.model.provider=anthropic} and an
 * {@code ANTHROPIC_API_KEY}, and every run stays under its budget cap like any other.
 *
 * <p>Guarantees: tools are sent strict ({@code strict: true}, {@code additionalProperties: false} on every object
 * of the schema), so Claude's arguments match the schema the tools validate. The prompt cache has a breakpoint
 * after the stable prefix (tools + system + task, {@link ModelRequest#stablePrefixMessages()}), which survives any
 * rewrite of the history after it, plus automatic caching of the conversation tail. The SDK's own retries are off
 * (retrying is the gateway's job), and the call waits on a future, so an interrupt returns at once. Arguments travel
 * as JSON trees (the SDK's Jackson 2), so a JSON null stays null both ways.
 */
public class AnthropicModel implements ModelAdapter {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final CacheControlEphemeral CACHE = CacheControlEphemeral.builder().build();
    private static final Set<String> SCHEMA_KEYS_SENT_APART = Set.of("type", "properties", "required");

    private final AnthropicClient client;
    private final String model;
    private final int contextWindow;

    public AnthropicModel(AnthropicClient client, String model, int contextWindow) {
        this.client = client;
        this.model = model;
        this.contextWindow = contextWindow;
    }

    /** Reads {@code ANTHROPIC_API_KEY} from the environment; never from config or a prompt. */
    public static AnthropicModel fromEnv(String model, int contextWindow, Duration timeout) {
        try {
            AnthropicClient client = AnthropicOkHttpClient.builder().fromEnv().maxRetries(0).timeout(timeout)
                    .logLevel(LogLevel.OFF).build(); // ANTHROPIC_LOG prints the text of errors: it can hold the key
            return new AnthropicModel(client, model, contextWindow);
        } catch (RuntimeException e) { // its text can quote what it couldn't read in the credential's settings
            throw new ModelCallException(Kind.BAD_REQUEST, "the Claude client can't be made ("
                    + e.getClass().getSimpleName() + "): check the ANTHROPIC_ settings and the credential profile");
        }
    }

    @Override
    public ModelReply complete(ModelRequest request) {
        CompletableFuture<Message> call = client.async().messages().create(params(request));
        try {
            return parse(call.get());
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            throw new ModelCallException(Kind.SERVER_ERROR, "the call was interrupted (run cancelled)", 0, e);
        } catch (ExecutionException e) {
            throw failure(e.getCause());
        } catch (AnthropicException unreadable) {
            throw failure(unreadable);
        }
    }

    MessageCreateParams params(ModelRequest request) {
        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(request.maxOutputTokens())
                .cacheControl(CACHE) // automatic: the tail of the conversation, so each turn reads the last one
                .thinking(ThinkingConfigDisabled.builder().build());
        List<TextBlockParam> system = new ArrayList<>();
        List<MessageParam> messages = new ArrayList<>();
        List<ContentBlockParam> blocks = new ArrayList<>();
        boolean assistantTurn = false;
        List<ChatMessage> in = request.messages();
        for (int i = 0; i < in.size(); i++) {
            ChatMessage m = in.get(i);
            boolean breakpoint = i == request.stablePrefixMessages() - 1;
            if (m.role() == ChatMessage.Role.SYSTEM && messages.isEmpty() && blocks.isEmpty()) {
                system.add(text(m.content(), breakpoint));
                continue;
            }
            // Claude alternates user and assistant: tool results and harness notes go in user turns.
            boolean assistant = m.role() == ChatMessage.Role.ASSISTANT;
            if (!blocks.isEmpty() && assistant != assistantTurn) {
                messages.add(turn(assistantTurn, blocks));
                blocks = new ArrayList<>();
            }
            assistantTurn = assistant;
            List<ContentBlockParam> next = blocks(m, breakpoint);
            // A tool_result must come first in the user turn that follows its tool_use, ahead of any note.
            blocks.addAll(m.role() == ChatMessage.Role.TOOL ? leadingToolResults(blocks) : blocks.size(), next);
        }
        if (!blocks.isEmpty()) {
            messages.add(turn(assistantTurn, blocks));
        }
        if (!system.isEmpty()) {
            params.systemOfTextBlockParams(system);
        }
        params.messages(messages);
        request.tools().forEach(tool -> params.addTool(strictTool(tool)));
        return params.build();
    }

    /** One message's blocks; with {@code breakpoint}, the last one carries the cache breakpoint. */
    private static List<ContentBlockParam> blocks(ChatMessage m, boolean breakpoint) {
        if (m.role() == ChatMessage.Role.TOOL) {
            var result = ToolResultBlockParam.builder().toolUseId(m.toolCallId()).content(m.content());
            if (breakpoint) {
                result.cacheControl(CACHE);
            }
            return List.of(ContentBlockParam.ofToolResult(result.build()));
        }
        List<ContentBlockParam> out = new ArrayList<>();
        if (!m.content().isBlank()) {
            out.add(ContentBlockParam.ofText(text(m.content(), breakpoint && m.toolCalls().isEmpty())));
        }
        for (int i = 0; i < m.toolCalls().size(); i++) {
            ToolCall call = m.toolCalls().get(i);
            var input = ToolUseBlockParam.Input.builder();
            if (tree(call.argumentsJson()) instanceof ObjectNode arguments) {
                arguments.properties().forEach(f -> input.putAdditionalProperty(f.getKey(),
                        JsonValue.fromJsonNode(f.getValue())));
            } // a garbled call is replayed as {}: its tool result already says what was wrong
            var use = ToolUseBlockParam.builder().id(call.id()).name(call.name()).input(input.build());
            if (breakpoint && i == m.toolCalls().size() - 1) {
                use.cacheControl(CACHE);
            }
            out.add(ContentBlockParam.ofToolUse(use.build()));
        }
        return out;
    }

    private static int leadingToolResults(List<ContentBlockParam> blocks) {
        int n = 0;
        while (n < blocks.size() && blocks.get(n).isToolResult()) {
            n++;
        }
        return n;
    }

    private static TextBlockParam text(String text, boolean breakpoint) {
        var block = TextBlockParam.builder().text(text);
        if (breakpoint) {
            block.cacheControl(CACHE);
        }
        return block.build();
    }

    private static MessageParam turn(boolean assistant, List<ContentBlockParam> blocks) {
        return assistant ? MessageParam.ofAssistantOfContentBlockParams(blocks)
                : MessageParam.ofUserOfContentBlockParams(blocks);
    }

    /** Strict tool use: Claude's arguments always match the schema, which must be closed on every object. */
    private static Tool strictTool(ToolDefinition definition) {
        JsonNode schema = closed(tree(definition.parametersJsonSchema()));
        var properties = Tool.InputSchema.Properties.builder();
        schema.path("properties").properties()
                .forEach(f -> properties.putAdditionalProperty(f.getKey(), JsonValue.fromJsonNode(f.getValue())));
        var input = Tool.InputSchema.builder().properties(properties.build());
        if (schema.path("required").isArray()) {
            List<String> required = new ArrayList<>();
            schema.path("required").forEach(r -> required.add(r.asText()));
            input.required(required);
        }
        for (Map.Entry<String, JsonNode> f : schema.properties()) {
            if (!SCHEMA_KEYS_SENT_APART.contains(f.getKey())) {
                input.putAdditionalProperty(f.getKey(), JsonValue.fromJsonNode(f.getValue()));
            }
        }
        return Tool.builder().name(definition.name()).description(definition.description())
                .inputSchema(input.build()).strict(true).build();
    }

    /** Adds {@code additionalProperties: false} to every object schema in the tree (Claude rejects strict schemas without it). */
    static JsonNode closed(JsonNode node) {
        if (node instanceof ObjectNode object) {
            JsonNode type = object.path("type");
            boolean isObject = "object".equals(type.asText()) || (type.isArray() && type.toString().contains("\"object\""))
                    || (type.isMissingNode() && object.has("properties"));
            if (isObject) {
                object.put("additionalProperties", false);
            }
            object.forEach(AnthropicModel::closed);
        } else if (node != null && node.isArray()) {
            node.forEach(AnthropicModel::closed);
        }
        return node;
    }

    private static ModelReply parse(Message message) {
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (ContentBlock block : message.content()) {
            block.text().ifPresent(t -> text.append(t.text())); // thinking blocks are left out on purpose
            block.toolUse().ifPresent(use -> calls.add(new ToolCall(use.id(), use.name(),
                    use._input().convert(JsonNode.class).toString())));
        }
        var u = message.usage();
        long cacheRead = u.cacheReadInputTokens().orElse(0L);
        long cacheWrite = u.cacheCreationInputTokens().orElse(0L);
        // Usage counts every prompt token; the provider reports uncached, cache-read and cache-write apart.
        var usage = new Usage((int) (u.inputTokens() + cacheRead + cacheWrite), (int) u.outputTokens(),
                (int) cacheRead, (int) cacheWrite, 0, 0);
        return new ModelReply(text.toString(), calls, usage, message.stopReason().map(Object::toString).orElse(""));
    }

    /**
     * Every failure of the SDK becomes ours, with its status, type and class name only: no cause and none of its text.
     * Messages and causes end up in Temporal's history and the trace, the HTTP library can quote a header that it
     * refuses, and an answer can repeat the key.
     */
    private static ModelCallException failure(Throwable e) {
        if (e instanceof AnthropicServiceException service) {
            int status = service.statusCode();
            Kind kind = status == 429 ? Kind.RATE_LIMITED
                    : status == 529 || status == 503 ? Kind.OVERLOADED
                    : status >= 500 || status == 408 ? Kind.SERVER_ERROR
                    : Kind.BAD_REQUEST;
            return new ModelCallException(kind, "Anthropic returned " + status
                    + service.type().map(t -> " " + t.value()).orElse(""), retryAfterMillis(service), null);
        }
        boolean noAnswer = e instanceof AnthropicIoException || e instanceof AnthropicInvalidDataException;
        if (!noAnswer && (e instanceof AnthropicException || e instanceof IllegalArgumentException)) {
            return new ModelCallException(Kind.BAD_REQUEST, "the request to Anthropic can't be sent ("
                    + e.getClass().getSimpleName() + "): is there a key, and does it hold a character that a header "
                    + "can't, such as a line break?");
        }
        Throwable reason = e.getCause() != null ? e.getCause() : e;
        return new ModelCallException(reason instanceof ConnectException ? Kind.UNREACHABLE : Kind.SERVER_ERROR,
                "no answer from Anthropic: " + reason.getClass().getSimpleName());
    }

    private static long retryAfterMillis(AnthropicServiceException e) {
        return e.headers().values("retry-after").stream().findFirst().map(v -> {
            try {
                return Long.parseLong(v.trim()) * 1000;
            } catch (NumberFormatException nfe) {
                return 0L;
            }
        }).orElse(0L);
    }

    private static JsonNode tree(String json) {
        try {
            return JSON.readTree(json == null ? "" : json);
        } catch (JsonProcessingException e) {
            return JSON.missingNode();
        }
    }

    @Override
    public String provider() {
        return "anthropic";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public int contextWindow() {
        return contextWindow;
    }
}
