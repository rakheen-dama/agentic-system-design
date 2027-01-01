package com.agenticsystemdesign.deepresearchagent.question;

import com.agenticsystemdesign.deepresearchagent.gateway.Form;
import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.UnreadableReplyException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Proposes the questions, before any page is fetched: it gets what the town asks, and nothing else. What it
 * returns is text. Nothing is searched until a person has sent the list.
 */
public final class Proposer {

    private static final List<String> HEADINGS =
            List.of("money", "safety", "complaints", "use", "lasting", "surroundings");

    static final String PLAN = """
            You plan the research for a town council. You write down which questions have to be answered \
            from outside before the council can decide. Others will look for the answers in the web: \
            studies, reports of other towns, newspapers.

            Write one question under each heading:
            - money: what it costs or saves from year to year
            - safety: what gets safer, or more dangerous: accidents, crime, injuries
            - complaints: what the people who live there would complain about
            - use: whether people do what is hoped for, or use it more
            - lasting: how long it lasts, and what has to be repaired
            - surroundings: health, animals, noise, air, rubbish
            Each question
            - asks about one thing only, and in general, not about this town;
            - is about something that other towns could have measured or counted, before and after they did \
            the same;
            - is asked as "Do ... ?", so that the answer is YES or NO. Only if a number is what the council \
            needs: "By how many percent less ... ?" or "By how many percent more ... ?".
            words: two to four single words for what is counted. Every page that answers the question holds \
            at least one of them.""";

    /** @param words may be none, if all that the model named stand in the town's own question */
    public record Proposal(String heading, String text, Kind kind, List<String> words) { }

    private final ModelGateway gateway;

    public Proposer(ModelGateway gateway) {
        this.gateway = gateway;
    }

    /** One call. @throws UnreadableReplyException if the reply isn't the form */
    public List<Proposal> propose(String asks, Run run) {
        JsonNode plan = Form.filledIn(gateway.complete(run, new ModelRequest("propose",
                List.of(Message.system(PLAN), Message.user("The council asks: " + asks)), 900, form())));
        return HEADINGS.stream().map(heading -> proposal(heading, plan.path(heading), asks))
                .filter(proposal -> !proposal.text().isEmpty()).toList();
    }

    private static Proposal proposal(String heading, JsonNode filled, String asks) {
        String text = OneLine.of(Form.text(filled, "question"));
        return new Proposal(heading, text, Kind.of(text), words(filled.path("words"), asks));
    }

    /** "speed limit" becomes two words. One that the town's own question has would stand on every page. */
    private static List<String> words(JsonNode proposed, String asks) {
        Set<String> everywhere = new HashSet<>(Way.words(asks.toLowerCase(Locale.ROOT)));
        return proposed.valueStream().map(words -> words.asString("").toLowerCase(Locale.ROOT))
                .flatMap(words -> Way.words(words).stream())
                .filter(word -> word.length() > 1 && !everywhere.contains(word)).distinct().limit(8).toList();
    }

    private static ObjectNode form() {
        Object[] fields = HEADINGS.stream().flatMap(heading -> Stream.of(heading,
                Form.object("question", Form.text(), "words", Form.atMost(4, Form.text())))).toArray();
        return Form.object(fields);
    }
}
