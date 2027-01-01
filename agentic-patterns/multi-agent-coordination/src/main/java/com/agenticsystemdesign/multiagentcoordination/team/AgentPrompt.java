package com.agenticsystemdesign.multiagentcoordination.team;

import com.agenticsystemdesign.multiagentcoordination.gateway.Message;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.needs.NeedsForm;
import com.agenticsystemdesign.multiagentcoordination.needs.PartNeeds;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Every word that an agent of the team reads, and how its reply is read. */
final class AgentPrompt {

    private static final int REPLY_TOKENS = 500;

    /** What it wrote down, and what it chose; {@code booking} is null if the part isn't wanted. */
    record Reply(PartNeeds needs, Booking booking) { }

    private AgentPrompt() { }

    /** The conversation so far: it grows when a choice goes back. */
    static List<Message> first(Offer offer) {
        Part part = offer.part();
        Letter letter = offer.read().letter();
        String others = Stream.of(Part.MUSIC, Part.SUPPER, Part.GAMES).filter(other -> other != part).map(Part::inWords)
                .collect(Collectors.joining(" and "));
        return new ArrayList<>(List.of(
                Message.system("""
                        %s

                        You plan %s, and nothing else. Colleagues plan %s for the same party. Answer with:
                        %s
                        - choice: an entry that has all of that. slot: a room and an hour in which this entry can start."""
                        .formatted(NeedsForm.about(letter.party()), part.inWords(), others, NeedsForm.explain(part))),
                Message.user("""
                        The customer writes: %s

                        The plan so far:
                        %s

                        What can be booked for %s, with the price for this party, and when it can start:
                        %s""".formatted(letter.text(), soFar(offer.read()), part, catalogue(offer)))));
    }

    static ModelRequest request(Offer offer, List<Message> conversation) {
        ObjectNode fields = NeedsForm.fields(offer.part());
        fields.set("choice", NeedsForm.oneOf(offer.entries().stream().map(Entry::id).toList()));
        fields.set("slot", NeedsForm.oneOf(offer.slots().stream().map(Offer.Slot::toString).toList()));
        return new ModelRequest(offer.part().toString(), conversation, REPLY_TOKENS, NeedsForm.object(fields));
    }

    /** Only what was offered counts, in capitals or not. Everything else is no answer: null. */
    static Reply read(Offer offer, String reply) {
        JsonNode said = NeedsForm.parse(reply);
        PartNeeds needs = NeedsForm.read(offer.part(), said);
        if (needs == null || !needs.wanted()) {
            return needs == null ? null : new Reply(needs, null);
        }
        String choice = NeedsForm.meant(said.path("choice"), offer.entries().stream().map(Entry::id));
        String place = NeedsForm.meant(said.path("slot"), offer.slots().stream().map(Offer.Slot::toString));
        for (Entry entry : offer.entries()) {
            for (Offer.Slot slot : offer.slots()) {
                if (entry.id().equals(choice) && slot.toString().equals(place)) {
                    return new Reply(needs, offer.booking(entry, slot, needs.understood()));
                }
            }
        }
        return null;
    }

    static Message goBack(Offer offer, List<String> wrong, List<Entry> haveEverything) {
        return Message.user("""
                That can't be booked:
                %s
                These have everything: %s. Choose again.""".formatted(
                wrong.stream().map("- "::concat).collect(Collectors.joining("\n")), haveEverything.stream()
                        .map(entry -> entry.id() + " (" + offer.times(entry) + ")").collect(Collectors.joining("; "))));
    }

    private static String soFar(Snapshot read) {
        return read.bookings().isEmpty() ? "- nothing yet" : read.bookings().stream()
                .map(booking -> "- %s: %s, %s, %d:00 to %d:00, £%d".formatted(booking.part(), booking.entry().name(),
                        booking.room(), booking.start(), booking.end(), booking.price()))
                .collect(Collectors.joining("\n"));
    }

    private static String catalogue(Offer offer) {
        return offer.entries().stream().map(entry -> "%s %s (%s): %s; %d hour%s; £%d; %s".formatted(entry.id(), entry.name(),
                entry.text().split(";")[0], entry.facts(), entry.hours(), entry.hours() > 1 ? "s" : "",
                entry.price(offer.read().letter().party()), offer.times(entry))).collect(Collectors.joining("\n"));
    }
}
