package com.agenticsystemdesign.contextengineering.context;

import com.agenticsystemdesign.contextengineering.budget.PriceTable;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.contextengineering.store.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Prompt caching and the shape of a context, measured. A provider can reuse the work it did for a prefix it has
 * seen; any change in the prefix ends the reuse at that point, and everything after it is processed again.
 *
 * <p>One long support conversation (instructions, the returns policy, a dozen turns, with the case status written
 * near the top), warmed once, then continued three ways when the status changes from "not created" to "created":
 * <ul>
 *   <li><b>APPEND</b>: leave the history alone; append a case update saying what is current.</li>
 *   <li><b>REWRITE</b>: correct the status block near the top. Tidier, and it breaks the prefix there.</li>
 *   <li><b>TRIM_HEAD</b>: drop the oldest exchange to save tokens. A smaller prompt that can cost more: the cache still
 *       matches up to the cut, but everything after it has shifted, so none of that is reused.</li>
 * </ul>
 * Each scenario warms its own cache first, so they don't share one. Costs use the price table: fresh input, cache
 * reads and output each at their own price (a shadow price for the local model).
 */
public class CacheLab {

    public enum Scenario { APPEND, REWRITE, TRIM_HEAD }

    /** One call's input split into what the cache supplied and what had to be processed fresh. */
    public record Call(String step, int inputTokens, int cachedTokens, int freshTokens, long prefillMs, long totalMs,
                       double costUsd, double inputCostUsd, double inputCostWithoutCacheUsd) { }

    public record Result(Scenario scenario, Call warm, Call next, String whatChanged) { }

    private static final String STATUS_BEFORE = "Case status: return for A2207 NOT created (pickup address unverified).";
    private static final Message FIRST_QUESTION =
            Message.user("Anything else I should know? One sentence.").withSection("customer");
    private static final String STATUS_AFTER = "Case status: return for A2207 CREATED (reference R-7F3A21).";

    private final ModelGateway gateway;
    private final Store store;
    private final PriceTable prices;

    public CacheLab(ModelGateway gateway, Store store, PriceTable prices) {
        this.gateway = gateway;
        this.store = store;
        this.prices = prices;
    }

    public List<Result> run(String runId, List<Scenario> scenarios) {
        List<Result> results = new ArrayList<>();
        for (Scenario s : scenarios) {
            // A new id at the very top makes every scenario of every run start from a prefix the server has never
            // seen. Without it, a second run hit the cache everywhere: Ollama's MLX runner still held snapshots of
            // the first run's prompts, rewritten ones included (README, live run).
            String lab = "Lab run " + java.util.UUID.randomUUID().toString().substring(0, 8) + ".\n";
            // Every call ends on a customer question: a request ending on an assistant turn is a prefill, which
            // Claude Haiku 5.5 rejects.
            List<Message> warmContext = conversation(lab, STATUS_BEFORE, false);
            warmContext.add(FIRST_QUESTION);
            ModelResponse warm = ask(runId, "cache-lab:warm", warmContext);
            List<Message> next = switch (s) {
                case APPEND -> {
                    List<Message> m = new ArrayList<>(warmContext);
                    m.add(Message.assistant(warm.content()));
                    m.add(Message.user("Case update from the store's systems (current; replaces earlier status): "
                            + STATUS_AFTER).withSection("case-update"));
                    yield m;
                }
                case REWRITE -> {
                    List<Message> m = conversation(lab, STATUS_AFTER, false);
                    m.add(FIRST_QUESTION);
                    m.add(Message.assistant(warm.content()));
                    yield m;
                }
                case TRIM_HEAD -> {
                    List<Message> m = conversation(lab, STATUS_BEFORE, true);
                    m.add(FIRST_QUESTION);
                    m.add(Message.assistant(warm.content()));
                    m.add(Message.user("Case update from the store's systems (current; replaces earlier status): "
                            + STATUS_AFTER).withSection("case-update"));
                    yield m;
                }
            };
            next.add(Message.user("Has my return been created? One sentence.").withSection("customer"));
            ModelResponse after = ask(runId, "cache-lab:" + s.name().toLowerCase(), next);
            results.add(new Result(s, call("warm", warm), call(s.name().toLowerCase(), after), switch (s) {
                case APPEND -> "history untouched; a case update appended at the end";
                case REWRITE -> "the status block near the top edited in place";
                case TRIM_HEAD -> "the oldest exchange removed to save tokens, then the update appended";
            }));
        }
        return results;
    }

    private ModelResponse ask(String runId, String purpose, List<Message> context) {
        return gateway.complete(ModelRequest.of(runId, purpose, context).withMaxOutputTokens(80).withTemperature(0.0));
    }

    /** Instructions, policy, the status near the top, and a dozen turns about the order. */
    List<Message> conversation(String lab, String status, boolean trimHead) {
        String rules = store.clauses().stream().map(c -> "- " + c.render()).collect(Collectors.joining("\n"));
        List<Message> m = new ArrayList<>(List.of(
                Message.system(lab + "You are the returns assistant for Harbour Electronics. Answer from the records "
                        + "below and the conversation. Keep replies short.\n\nPolicy " + store.policyVersion()
                        + ":\n" + rules),
                Message.user("Store records: customer Jordan (C-1042), region ZA-WC.\n"
                        + store.orderFacts(store.order("A2207").orElseThrow()) + "\n" + status)
                        .withSection("preload")));
        String[][] exchanges = {
                {"Hi, I have a question about my headphones from order A2207.", "Of course. What would you like to know about your Arc 300 headphones?"},
                {"The left ear cup has been silent since I first used them.", "I'm sorry to hear that. A fault present on first use counts as faulty on arrival."},
                {"Can I still return them? It has been a while.", "Yes: items faulty on arrival can be returned within 60 days of delivery, and yours has 19 days left."},
                {"Do I need the original box?", "No. For an item that was faulty on arrival, the packaging doesn't matter."},
                {"How do I send them back?", "The returns portal books a courier to collect them once your pickup address is verified."},
                {"I tried the portal yesterday and it failed.", "That matches our records: the pickup address couldn't be verified, so no return was created."},
                {"How do I verify my address?", "You'll get an SMS code at the phone number on your account; enter it in the portal."},
                {"Done, I entered the code this morning.", "Thank you. I'll check the portal status for you."},
                {"Will I get a refund or a new pair?", "A faulty item in warranty can be replaced if the same colour is in stock in your region; otherwise you choose a refund or repair."},
                {"Is the black one in stock in Cape Town?", "Yes, there are units of the black Arc 300 in the Western Cape."},
                {"How long does a refund take if I choose that?", "Refunds go to your original payment method within 5 business days of the item reaching our warehouse."},
                {"OK, a replacement please.", "Noted: you'd like a replacement once the return is booked."},
        };
        for (int i = trimHead ? 1 : 0; i < exchanges.length; i++) {
            m.add(Message.user(exchanges[i][0]).withSection("history"));
            m.add(Message.assistant(exchanges[i][1]).withSection("history"));
        }
        return m;
    }

    private Call call(String step, ModelResponse r) {
        Usage u = r.usage();
        double inputCost = prices.cost(r.model(), new Usage(u.inputTokens(), 0, u.cachedInputTokens(),
                u.cacheWriteTokens(), 0));
        double withoutCache = prices.cost(r.model(), new Usage(u.inputTokens(), 0, 0, 0, 0));
        return new Call(step, u.inputTokens(), u.cachedInputTokens(), u.freshInputTokens(), r.timings().prefillMs(),
                r.timings().totalMs(), r.costUsd(), inputCost, withoutCache);
    }
}
