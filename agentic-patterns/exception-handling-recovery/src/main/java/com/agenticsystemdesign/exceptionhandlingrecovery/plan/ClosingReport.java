package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Ending;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry.State;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.UndoLedger;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Needs;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Catalogue;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Supplier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What we tell the customer: the ledger, written out. No model writes any of it, so it can't say more than was
 * recorded.
 *
 * @param booked       the day out is on
 * @param needsAPerson how many bookings stand, or may stand, that nobody wants
 */
public record ClosingReport(boolean booked, int needsAPerson, String headline, List<String> lines) {

    public static ClosingReport of(PlanRequest request, Ending ending, List<Entry> entries, List<Needs> understood) {
        boolean booked = ending == Ending.COMPLETE;
        int stuck = (int) entries.stream().filter(entry -> entry.state() == State.NEEDS_A_PERSON).count();
        String headline = booked ? "Your day out on " + request.when() + " is booked."
                : stuck > 0 ? "Your day out on " + request.when() + " is off."
                : "Nothing is booked for " + request.when() + ".";
        if (stuck > 0) {
            headline += stuck == 1 ? " 1 booking needs a person to sort it out."
                    : " " + stuck + " bookings need a person to sort them out.";
        }

        List<String> lines = new ArrayList<>();
        lines.add(switch (ending) {
            case COMPLETE -> "We can only look for: " + Arrays.stream(Requirement.values()).map(Requirement::label)
                    .collect(Collectors.joining(", ")) + ". If you need anything else, such as food without another "
                    + "allergen, nobody has checked it: please tell us.";
            case NOTHING_SUITS -> nobodyConfirmed(understood.getLast().need(), entries);
            case CALLED_OFF -> "You called it off.";
            case ASSISTANT_UNAVAILABLE -> "Our assistant couldn't work out what you need.";
        });
        for (Needs needs : understood) {
            lines.add(lookedFor(request, needs));
            List<Supplier> asked = Catalogue.meeting(needs.need(), needs.required(), request.people());
            Catalogue.ALL.stream().filter(supplier -> supplier.need() == needs.need() && !asked.contains(supplier))
                    .forEach(supplier -> lines.add("Not asked: %s (%s).".formatted(supplier.name(),
                            supplier.description())));
        }
        entries.forEach(entry -> lines.add(line(entry)));
        return new ClosingReport(booked, stuck, headline, List.copyOf(lines));
    }

    /** Only a supplier that said no is said to have said no: one that never answered may have booked. */
    private static String nobodyConfirmed(Need need, List<Entry> entries) {
        List<Entry> asked = entries.stream().filter(entry -> entry.need() == need).toList();
        String what = " offers what the " + need.label() + " needs";
        return asked.isEmpty() ? "Nobody we work with" + what + "."
                : asked.stream().allMatch(entry -> entry.state() == State.REFUSED) ? "Nobody who" + what
                + " could take you." : "Nobody who" + what + " confirmed a booking in time.";
    }

    private static String lookedFor(PlanRequest request, Needs needs) {
        String found = Requirement.of(needs.need()).stream().filter(needs.required()::contains)
                .map(item -> item.label() + quote(request.wishes(), needs.ticked().get(item)))
                .collect(Collectors.joining(", "));
        return "For the " + needs.need().label() + " we looked for" + (found.isEmpty() ? " nothing special." : ": "
                + found + ".");
    }

    /** The model says where it read this. We repeat the words only if they are in the request, and from there. */
    private static String quote(String wishes, String says) {
        String words = says.replaceAll("^[\\s\"'“”‘’]+|[\\s\"'“”‘’]+$", "");
        Matcher inRequest = Pattern.compile(Pattern.quote(words), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .matcher(wishes);
        return words.isEmpty() || words.equalsIgnoreCase("nothing") || !inRequest.find() ? ""
                : " (\"" + inRequest.group() + "\")";
    }

    private static String line(Entry entry) {
        Supplier supplier = Catalogue.supplier(entry.supplier());
        String name = supplier.name();
        String reference = entry.reference().isEmpty() ? "" : ", reference " + entry.reference();
        String need = entry.need().label();
        return need.substring(0, 1).toUpperCase() + need.substring(1) + ": " + switch (entry.state()) {
            case REQUESTED -> name + " was asked and hasn't answered.";
            case BOOKED -> "%s is booked%s (%s).".formatted(name, reference, supplier.description());
            case REFUSED -> name + " said no: " + entry.text() + ".";
            case CANCELLED -> name + " was booked and is cancelled.";
            case NOTHING_THERE -> name + " didn't answer. The request is cancelled, and nothing is booked there.";
            case NEEDS_A_PERSON -> entry.text().equals(UndoLedger.NO_ANSWER)
                    ? "%s may still be booked%s; it didn't answer the cancellation. Quote request %s."
                            .formatted(name, reference, entry.key())
                    : "%s is still booked%s: \"%s\".".formatted(name, reference, entry.text());
        };
    }
}
