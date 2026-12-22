package com.agenticsystemdesign.exceptionhandlingrecovery.naive;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer.Fate;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Needs;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Organiser;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Run;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Catalogue;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.NoAnswerException;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Supplier;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Suppliers;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The same job without the pattern, as a careful first version would do it: it notes every error, it cancels what it
 * booked, and it asks the model for nothing but the truth. Compare:
 * <ul>
 *   <li>the key is made up per call and forgotten, so a request without an answer can't be asked about or undone;</li>
 *   <li>the bookings are a list in memory, so a crash forgets them all;</li>
 *   <li>the model writes the reply from the notes, and the notes don't know about the coach.</li>
 * </ul>
 * A {@code cancel} tool for the model wouldn't help: there is no reference and no key to hand to it.
 */
@Component
public class NaiveOrganiser {

    private record Booking(String key, Supplier supplier) { }

    private final Organiser organiser;
    private final Suppliers suppliers;

    public NaiveOrganiser(Organiser organiser, Suppliers suppliers) {
        this.organiser = organiser;
        this.suppliers = suppliers;
    }

    /** @return the reply to the customer */
    public String organise(Run run, PlanRequest request) {
        List<String> notes = new ArrayList<>();
        List<Booking> bookings = new ArrayList<>();
        if (!bookEverything(run, request, notes, bookings)) {
            bookings.reversed().forEach(booking -> notes.add(booking.supplier().name() + ": " + cancel(booking)));
        }
        return organiser.reply(run, request, notes);
    }

    private boolean bookEverything(Run run, PlanRequest request, List<String> notes, List<Booking> bookings) {
        for (Need need : Need.values()) {
            String label = need.label().substring(0, 1).toUpperCase() + need.label().substring(1) + ": ";
            Needs needs = organiser.read(run, need, request);
            if (needs.failed()) {
                notes.add(label + "our assistant couldn't work out what the request needs.");
                return false;
            }
            int before = bookings.size();
            for (Supplier supplier : Catalogue.meeting(need, needs.required(), request.people())) {
                if (bookings.size() == before) {
                    notes.add(label + book(request, supplier, bookings));
                }
            }
            if (bookings.size() == before) {
                notes.add(label + "nothing that is left suits the request.");
                return false;
            }
        }
        return true;
    }

    private String book(PlanRequest request, Supplier supplier, List<Booking> bookings) {
        String key = UUID.randomUUID().toString();
        try {
            Answer answer = suppliers.book(key, supplier.id(), request.day(), request.people());
            if (answer.fate() != Fate.BOOKED) {
                return supplier.name() + " said no: " + answer.text() + ".";
            }
            bookings.add(new Booking(key, supplier));
            return supplier.name() + " is booked.";
        } catch (NoAnswerException e) {
            return supplier.name() + " didn't answer; the request timed out.";
        }
    }

    private String cancel(Booking booking) {
        try {
            Answer answer = suppliers.cancel(booking.key(), booking.supplier().id());
            return answer.fate() == Fate.BOOKED ? "still booked, " + answer.text() + "." : "cancelled.";
        } catch (NoAnswerException e) {
            return "didn't answer the cancellation.";
        }
    }
}
