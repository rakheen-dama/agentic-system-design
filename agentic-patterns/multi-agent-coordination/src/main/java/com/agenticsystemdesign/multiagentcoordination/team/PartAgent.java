package com.agenticsystemdesign.multiagentcoordination.team;

import com.agenticsystemdesign.multiagentcoordination.gateway.Message;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.needs.NeedsForm;
import com.agenticsystemdesign.multiagentcoordination.needs.PartNeeds;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import java.util.List;

/** One agent for one part. It sees the letter, the sheet, and what is still free in the catalogue of its part. */
public final class PartAgent implements Agent {

    private static final int TRIES = 3;

    private final Mill mill;
    private final ModelGateway gateway;
    private final Run run;

    public PartAgent(Mill mill, ModelGateway gateway, Run run) {
        this.mill = mill;
        this.gateway = gateway;
        this.run = run;
    }

    /** From one reading of the sheet to one choice. The choice carries the letter that was in the request. */
    @Override
    public Answer answer(Part part, Snapshot read, int kept) {
        Offer offer = Offer.of(mill, part, read, kept);
        if (offer.entries().isEmpty()) {
            return Answer.none("nothing left to book for £%d, so nobody was asked".formatted(offer.money()));
        }
        List<Message> conversation = AgentPrompt.first(offer);
        for (int tries = 1; ; tries++) {
            // the model: seconds
            String text = gateway.complete(run, AgentPrompt.request(offer, conversation)).content();
            AgentPrompt.Reply reply = AgentPrompt.read(offer, text);
            if (reply == null) {
                return Answer.none(NeedsForm.UNREADABLE);
            }
            PartNeeds needs = reply.needs();
            if (!needs.wanted()) {
                return Answer.notWanted(needs.understood());
            }
            List<String> wrong = offer.whatIsWrong(reply.booking(), needs);
            if (wrong.isEmpty()) {
                return Answer.chosen(reply.booking(), atLeast(part, read.letter(), needs));
            }
            List<Entry> haveEverything = offer.matching(needs);
            if (haveEverything.isEmpty()) {
                return Answer.none("nothing that can still be booked has all of this", needs.understood());
            }
            if (tries == TRIES) {
                return Answer.none("no choice that fits its own needs: " + String.join("; ", wrong),
                        needs.understood());
            }
            conversation.add(Message.assistant(text));
            conversation.add(AgentPrompt.goBack(offer, wrong, haveEverything));
        }
    }

    /** What the others should leave for this part: the cheapest entry that has these needs, on an empty sheet. */
    private int atLeast(Part part, Letter letter, PartNeeds needs) {
        return Offer.of(mill, part, new Snapshot(letter, List.of()), 0).matching(needs).stream()
                .mapToInt(entry -> entry.price(letter.party())).min().orElseThrow();
    }
}
