package com.agenticsystemdesign.multiagentcoordination.mill;

/** One line of a catalogue: prose for the model, facts and a price for the code. */
public record Entry(String id, Part part, String name, int fee, int perGuest, int hours, boolean socket, Place place,
                    Facts facts, String text) {

    public int price(Party party) {
        return fee + perGuest * party.guests();
    }
}
