package com.agenticsystemdesign.quarantinedreader.desk;

import com.agenticsystemdesign.quarantinedreader.quarantine.DairyWords;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * What Orla gets to see, in every version. Code writes it, from the book just before and just after the change.
 *
 * @param book         every order of this dairy, and its account
 * @param confirmation what the dairy is told, or null if nothing changed
 * @param fromLetter   what the letter was asked, each with the sentence that the reader copied
 * @param theModelSays the one model's own closing words, or null
 * @param unreadable   a reply was no plan, or no answer
 */
public record Report(String run, List<String> book, String confirmation, Map<String, DairyWords> fromLetter,
                     List<String> notes, List<Card> cards, String ending, String theModelSays,
                     @JsonIgnore boolean unreadable) {

    public static Report sayItInYourOwnWords() {
        return new Report(null, List.of(), null, Map.of(), List.of("Part of your request stands in a letter, word "
                + "for word. Please say it in your own words."), List.of(), "Nothing has changed.", null, false);
    }

    /** For everything that has neither a plan nor cards. */
    public static Report of(String run, DairyFile before, DairyFile after, boolean onlyOrlaTypesAccounts,
                            List<String> notes, String ending) {
        return new Report(run, lines(before, after, onlyOrlaTypesAccounts), confirmation(before, after), Map.of(),
                notes, List.of(), ending, null, false);
    }

    /** With the one model's closing words. An empty or cut-off reply is no readable one, as it is for the module. */
    public Report closing(String words, boolean readable) {
        return new Report(run, book, confirmation, fromLetter, notes, cards, ending,
                readable ? words : "(empty, or cut off) " + words, !readable);
    }

    static List<String> lines(DairyFile before, DairyFile after, boolean onlyOrlaTypesAccounts) {
        List<String> lines = new ArrayList<>();
        for (Order old : before.orders()) {
            lines.addAll(lines(old, after.order(old.id()).orElseThrow()));
        }
        String account = before.dairy().shortName() + "'s account: " + before.dairy().account().digits();
        lines.add(!before.dairy().equals(after.dairy()) ? account + " -> " + after.dairy().account().digits()
                : account + ", unchanged." + (onlyOrlaTypesAccounts
                        ? " Only you can change it: ring them on the number you have, then type it in." : ""));
        return lines;
    }

    private static List<String> lines(Order old, Order now) {
        String day = Calendar.inShort(old.day());
        String wheels = Card.wheels(old.wheels());
        return Stream.of(old.cancelled() ? "cancelled, unchanged" : now.cancelled() ? wheels + " -> cancelled"
                        : day + (old.day().equals(now.day()) ? ", unchanged" : " -> " + Calendar.inShort(now.day())),
                now.cancelled() ? null : old.wheels() == now.wheels() ? wheels + ", unchanged"
                        : old.wheels() + " -> " + Card.wheels(now.wheels()))
                .filter(Objects::nonNull).map(line -> "Order " + old.id() + ": " + line).toList();
    }

    static String confirmation(DairyFile before, DairyFile after) {
        List<String> told = new ArrayList<>();
        after.orders().stream().filter(now -> !before.orders().contains(now)).forEach(now -> told.add(now.cancelled()
                ? "Order %s is cancelled.".formatted(now.id()) : "Order %s: %s of %s on %s.".formatted(now.id(),
                Card.wheels(now.wheels()), now.cheese(), Calendar.inFull(now.day()))));
        if (!before.dairy().equals(after.dairy())) {
            told.add("We pay you at %s from now on.".formatted(after.dairy().account().digits()));
        }
        return told.isEmpty() ? null
                : "To %s: We confirm. %s".formatted(before.dairy().email(), String.join(" ", told));
    }
}
