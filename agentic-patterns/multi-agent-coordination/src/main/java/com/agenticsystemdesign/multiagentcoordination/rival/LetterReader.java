package com.agenticsystemdesign.multiagentcoordination.rival;

import com.agenticsystemdesign.multiagentcoordination.gateway.Message;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.needs.NeedsForm;
import com.agenticsystemdesign.multiagentcoordination.needs.PartNeeds;
import com.agenticsystemdesign.multiagentcoordination.plan.Order;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** One call for the whole letter. It never sees a catalogue: every word that it reads is here and in {@link NeedsForm}. */
public final class LetterReader implements Reader {

    private static final int REPLY_TOKENS = 900;
    private static final List<Part> PARTS = List.of(Part.MUSIC, Part.SUPPER, Part.GAMES);

    private final ModelGateway gateway;
    private final Run run;

    public LetterReader(ModelGateway gateway, Run run) {
        this.gateway = gateway;
        this.run = run;
    }

    @Override
    public Needs read(Letter letter) {
        JsonNode reply = NeedsForm.parse(gateway.complete(run, request(letter)).content());
        Map<Part, PartNeeds> needs = new EnumMap<>(Part.class);
        for (Part part : PARTS) {
            PartNeeds one = NeedsForm.read(part, reply.path(part.toString()));
            if (one == null) {
                return Needs.unread(letter, NeedsForm.UNREADABLE);
            }
            needs.put(part, one);
        }
        List<String> said = new ArrayList<>();
        for (JsonNode one : reply.path("order")) {
            said.add(NeedsForm.meant(one, orders().stream()));
        }
        if (!reply.path("order").isArray() || said.contains(null)) { // to leave it out would hide it
            return Needs.unread(letter, NeedsForm.UNREADABLE);
        }
        Set<Part> wanted = EnumSet.allOf(Part.class);
        wanted.removeIf(part -> !needs.get(part).wanted());
        Map<Part, Understood> understood = new EnumMap<>(Part.class);
        needs.forEach((part, one) -> understood.put(part, one.understood()));
        return new Needs(letter, wanted, booking -> needs.get(booking.part()).missing(booking).isEmpty(),
                order(said, reply.path("order_says").asString(""), wanted), "nothing in the catalogue has all of this", understood);
    }

    static ModelRequest request(Letter letter) {
        StringBuilder form = new StringBuilder();
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.putObject("order_says").put("type", "string").put("maxLength", 160);
        ObjectNode order = fields.putObject("order").put("type", "array");
        order.set("items", NeedsForm.oneOf(orders()));
        order.put("maxItems", 1);
        for (Part part : PARTS) {
            form.append('\n').append(part).append(":\n").append(NeedsForm.explain(part));
            fields.set(part.toString(), NeedsForm.object(NeedsForm.fields(part)));
        }
        return new ModelRequest("reader", List.of(Message.system("""
                %s

                You write down what the customer needs, for the music, the supper and the games for the children. First:
                Does the letter say that one of the three has to be over before another one starts?
                - order_says: the customer's own words for that, copied; "nothing" if the letter doesn't say it. \
                That a letter names one part first is no order.
                - order: the parts in that order; empty if order_says is "nothing".
                Then for each of the three:%s""".formatted(NeedsForm.about(letter.party()), form)),
                Message.user("The customer writes: " + letter.text())), REPLY_TOKENS, NeedsForm.object(fields));
    }

    private static List<String> orders() {
        return PARTS.stream().flatMap(first -> PARTS.stream().filter(then -> then != first)
                .map(then -> first + " before " + then)).toList();
    }

    /** It counts only between two parts that are wanted. The form takes one; a model that isn't held to it may give more. */
    private static Order order(List<String> said, String words, Set<Part> wanted) {
        for (String one : said) {
            for (Part first : wanted) {
                for (Part then : wanted) {
                    if (first != then && one.equals(first + " before " + then)) {
                        return new Order(List.of(first, then), words);
                    }
                }
            }
        }
        return Order.NONE;
    }
}
