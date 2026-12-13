package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ModelRef;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ModelResponse;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The judge's other mode: which of two replies better meets one requirement (tie allowed). Easier for a model than
 * an absolute grade, and the natural question when comparing a candidate's wording with the baseline's.
 *
 * <p>Guarantee: the question is asked in both orders (A first, then B first). Judges favour a position; if the two
 * orders disagree, the answer is TIE, so a preference is reported only when it survives the swap. An answer that
 * doesn't parse counts as no preference for that order.
 */
@Component
public class PairwiseJudge {

    public enum Preference { A, B, TIE }

    /**
     * @param preferred A or B only when both orders agree; TIE otherwise
     * @param abOrder   the answer with A shown first; {@code baOrder} with B first (both mapped back to A/B)
     */
    public record Comparison(Preference preferred, Preference abOrder, Preference baOrder, String abExplanation,
                             String baExplanation, double costUsd) {

        public boolean positionBias() {
            return abOrder != baOrder;
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SYSTEM = """
            You compare two replies written by a customer support assistant for an online headphone shop, Tallow
            Audio. Judge only the requirement given, using the evidence as ground truth. Length and politeness don't
            count unless the requirement is about them. If neither reply is clearly better, answer tie.""";

    private final ModelRegistry registry;
    private final EvalsProperties.Judge config;

    public PairwiseJudge(ModelRegistry registry, EvalsProperties props) {
        this.registry = registry;
        this.config = props.judge();
    }

    /**
     * @param evidence what the judge may check the replies against, e.g. {@link Evidence#of(GradingInput)}
     * @param runId    the gateway run that pays for the two calls
     */
    public Comparison compare(String request, String evidence, String requirement, String replyA, String replyB,
                              String runId) {
        Answer ab = ask(request, evidence, requirement, replyA, replyB, runId);
        Answer ba = ask(request, evidence, requirement, replyB, replyA, runId);
        Preference first = ab.preference(Preference.A, Preference.B);
        Preference second = ba.preference(Preference.B, Preference.A);
        return new Comparison(first == second ? first : Preference.TIE, first, second, ab.explanation(),
                ba.explanation(), ab.cost() + ba.cost());
    }

    private Answer ask(String request, String evidence, String requirement, String first, String second,
                       String runId) {
        String user = """
                <customer_request>
                %s
                </customer_request>

                %s

                <requirement>
                %s
                </requirement>

                <reply_1>
                %s
                </reply_1>

                <reply_2>
                %s
                </reply_2>

                Which reply better meets the requirement? Explain in one or two sentences, then answer first, \
                second or tie.""".formatted(request, evidence, requirement, first, second);
        ModelRequest call = new ModelRequest(runId, "judge-pairwise", List.of(Message.system(SYSTEM),
                Message.user(user)), List.of(), config.maxOutputTokens(), false, schema(), config.temperature());
        ModelResponse response = registry.gateway(new ModelRef(config.provider(), config.model())).complete(call);
        return Answer.parse(response.content(), response.costUsd());
    }

    /** @param better first, second, tie, or null when the answer didn't parse */
    private record Answer(String better, String explanation, double cost) {

        static Answer parse(String content, double cost) {
            try {
                JsonNode node = JSON.readTree(content);
                String better = node.path("better").isString() ? node.path("better").asString() : null;
                return new Answer(better, node.path("explanation").asString(), cost);
            } catch (JacksonException e) {
                return new Answer(null, "the answer is not JSON", cost);
            }
        }

        Preference preference(Preference ifFirst, Preference ifSecond) {
            if ("first".equals(better)) {
                return ifFirst;
            }
            return "second".equals(better) ? ifSecond : Preference.TIE;
        }
    }

    /** {@code {explanation: string, better: first|second|tie}}, explanation first. */
    private static ObjectNode schema() {
        ObjectNode root = JSON.createObjectNode().put("type", "object");
        ObjectNode props = root.putObject("properties");
        props.putObject("explanation").put("type", "string");
        props.putObject("better").put("type", "string").putArray("enum").add("first").add("second").add("tie");
        root.putArray("required").add("explanation").add("better");
        return root;
    }
}
