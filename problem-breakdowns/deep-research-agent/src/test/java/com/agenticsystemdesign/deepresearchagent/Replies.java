package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * What the reader answers: what a test says, then what the real model answered to exactly this request, then "nothing".
 */
public final class Replies implements Function<ModelRequest, ModelResponse> {

    private final List<Recorded> runs;
    private final Map<String, String> said = new HashMap<>();

    public Replies(Recorded... runs) {
        this.runs = List.of(runs);
    }

    /** The first question about a page of yes or no. */
    public Replies says(Page page, String answer, int sentence) {
        return to("what", page, "{\"in_short\": \"x\", \"answer\": \"%s\", \"answer_sentence\": %d}".formatted(answer, sentence));
    }

    /** The first question about a page, for a percentage. */
    public Replies says(Page page, int sentence) {
        return to("what", page, "{\"in_short\": \"It is 90 percent.\", \"answer_sentence\": %d}".formatted(sentence));
    }

    /** The second question. */
    public Replies knows(Page page, String found, String how, String sells) {
        return to("how", page, """
                {"who_found_out": "%s", "how_sentences": %s, "publisher_sells": "%s", "paid_sentence": 0}"""
                .formatted(found, how, sells));
    }

    /** The third question: what does a newer page of the same house do with the older one? */
    public Replies takesBack(Page newer, Page older, String word, int sentence) {
        said.put("still " + head(newer) + " " + older.published(),
                "{\"takes_back\": \"%s\", \"sentence\": %d}".formatted(word, sentence));
        return this;
    }

    public Replies to(String purpose, Page page, String reply) {
        said.put(purpose + " " + head(page), reply);
        return this;
    }

    @Override
    public ModelResponse apply(ModelRequest request) {
        String user = request.messages().getLast().content();
        String older = request.purpose().equals("still") ? " " + user.replaceAll("(?s).*\nOn (\\S+) they wrote: .*", "$1") : "";
        String reply = said.get(request.purpose() + " " + user.lines().findFirst().orElseThrow() + older);
        if (reply != null) {
            return ScriptedModel.reply(reply);
        }
        return runs.stream().filter(run -> ReplayedModel.knows(run, request)).findFirst()
                .map(run -> ReplayedModel.reply(run, request)).orElseGet(() -> ScriptedModel.reply("""
                        {"in_short": "nothing", "answer": "NOTHING_ABOUT_IT", "answer_sentence": 0,
                         "takes_back": "ABOUT_SOMETHING_ELSE", "sentence": 0}"""));
    }

    private static String head(Page page) {
        return "The page, published by %s on %s, written by %s:".formatted(page.site(), page.published(), page.author());
    }
}
