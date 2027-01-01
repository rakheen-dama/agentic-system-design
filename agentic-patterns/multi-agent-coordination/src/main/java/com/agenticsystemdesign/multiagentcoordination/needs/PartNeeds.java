package com.agenticsystemdesign.multiagentcoordination.needs;

import com.agenticsystemdesign.multiagentcoordination.mill.Place;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.util.ArrayList;
import java.util.List;

/**
 * What a model wrote down about one part, before anything is chosen. Code holds every choice against it; whether the letter
 * was read rightly, code can't tell.
 *
 * @param asked what the customer asks of it, in the model's own words
 */
public record PartNeeds(String asked, boolean wanted, Wish wish, boolean withoutSteps, Place place) {

    /** What the booking lacks of it. Nothing: it has everything. */
    public List<String> missing(Booking booking) {
        List<String> no = new ArrayList<>(wish.missing(booking.entry()));
        if (withoutSteps && !booking.room().withoutSteps()) {
            no.add(booking.room() + " has steps");
        }
        if (place != Place.ANYWHERE && (place == Place.INDOORS) != booking.room().indoors()) {
            no.add(booking.room() + " isn't " + place);
        }
        return no;
    }

    public Understood understood() {
        List<String> fields = new ArrayList<>();
        if (wanted) {
            fields.add(wish.toString());
            fields.add(withoutSteps ? "no steps" : "");
            fields.add(switch (place) {
                case ANYWHERE -> "";
                case INDOORS -> "indoors";
                case OPEN_AIR -> "in the open air";
            });
            fields.removeIf(String::isEmpty);
        }
        return new Understood(String.join(", ", fields), asked);
    }
}
