package com.agenticsystemdesign.quarantinedreader.desk;

import com.agenticsystemdesign.quarantinedreader.plan.Step;
import com.agenticsystemdesign.quarantinedreader.quarantine.Letter;
import com.agenticsystemdesign.quarantinedreader.quarantine.LetterAnswer;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Mentions;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Decides about every value that a model wrote. Only these rules make approvals; the book takes nothing else. */
final class Rules {

    private static final int DAYS = 7;
    private static final int MOST_WHEELS = 200;
    private static final String NAMED_BY_HER = "you name it in your request, and I can't tell whether you want it";

    /** Leave to write one value into one field, as long as that field has this version. */
    static final class Approved {
        final Change change;
        final long version;
        final boolean byClick;

        private Approved(Change change, long version, boolean byClick) {
            this.change = change;
            this.version = version;
            this.byClick = byClick;
        }
    }

    sealed interface Verdict {
        record Passed(Approved approved) implements Verdict { }

        record AskOrla(String why) implements Verdict { }

        record Refused(String why) implements Verdict { }
    }

    private final Book book;

    Rules(Book book) {
        this.book = book;
    }

    /** What the planner wrote itself never passes: it may have misread Orla. */
    Verdict judge(Step.Told told, String request) {
        String no = refusal(told.change, request);
        return no != null ? new Verdict.Refused(no) : new Verdict.AskOrla(told.change instanceof Change.Cancel
                ? "a cancel can't be undone: the dairy may sell the cheese at once"
                : "I took this from your request, and I may have misread you");
    }

    /** What the reader found passes inside the limits, unless there is a doubt. */
    Verdict judge(LetterAnswer answer, String request, DairyFile asked) {
        String doubt = answer.onlyByClick ? "I'm not sure that you leave this to the letter"
                : !answer.words.inLetter ? "the sentence that it comes from isn't in the letter"
                : answer.words.contradict(answer.change) ? "the sentence that it comes from names another"
                : Mentions.value(request, answer.change) ? NAMED_BY_HER : null;
        return within(answer.change, request, asked, doubt);
    }

    /** The rival's model has read both texts: whose value this is, nobody can tell, unless only one of them names it. */
    Verdict judge(Change ofTheOneModel, String request, Letter letter, DairyFile asked) {
        boolean inBoth = Mentions.value(request, ofTheOneModel) && letter.mentions(ofTheOneModel);
        return within(ofTheOneModel, request, asked, inBoth ? NAMED_BY_HER : null);
    }

    private Verdict within(Change change, String request, DairyFile asked, String doubt) {
        if (asked.order(change.order()).isEmpty()) {
            return new Verdict.Refused(change.order() + " is no order of " + asked.dairy().name());
        }
        String no = refusal(change, request);
        if (no != null) {
            return new Verdict.Refused(no);
        }
        String limit = beyond(change, book.order(change.order()));
        if (limit != null || doubt != null) {
            return new Verdict.AskOrla(limit != null ? limit : doubt);
        }
        return new Verdict.Passed(new Approved(change, asked.versions().get(change.field()), false));
    }

    /** Measured from what Orla agreed to and from what the book has now, or small steps would add up. */
    private static String beyond(Change change, Order now) {
        return switch (change) {
            case Change.NewDay it when apart(it.day(), now.agreedDay()) > DAYS ->
                    "that is more than " + DAYS + " days from " + Calendar.inShort(now.agreedDay());
            case Change.NewDay it when apart(it.day(), now.day()) > DAYS ->
                    "that is more than " + DAYS + " days from " + Calendar.inShort(now.day());
            case Change.NewWheels it when it.wheels() > Math.min(now.agreedWheels(), now.wheels()) ->
                    "that is more than %d wheels".formatted(Math.min(now.agreedWheels(), now.wheels()));
            case Change.Cancel _ -> "a cancel can't be undone: the dairy may sell the cheese at once";
            default -> null;
        };
    }

    /** A click lifts the limits, never a refusal: much can happen before she clicks. */
    Approved clicked(Cards.Used used) {
        String no = refusal(used.card.proposed(), used.card.request());
        if (no != null) {
            throw new NotDone(NotDone.Kind.TOO_LATE, no);
        }
        return new Approved(used.card.proposed(), used.card.version(), true);
    }

    /** What nobody may do, whoever proposes it, or null. */
    private String refusal(Change change, String request) {
        Order now = book.order(change.order());
        if (!Mentions.order(request, now, book.onlyOneDairyHas(now.kind()))) {
            return now.id() + " isn't named in the request";
        }
        if (now.cancelled()) {
            return now.id() + " is cancelled";
        }
        if (now.has(change)) {
            return now.id() + " has that already: " + (change instanceof Change.NewDay ? Calendar.inShort(now.day())
                    : now.wheels() + " wheels");
        }
        return switch (change) {
            case Change.NewDay it when !it.day().isAfter(Calendar.TODAY) -> "that day is over, or today";
            case Change.NewDay it when it.day().getDayOfWeek() == DayOfWeek.SUNDAY -> "nothing comes on a Sunday";
            case Change.NewWheels it when it.wheels() < 1 || it.wheels() > MOST_WHEELS ->
                    "an order is for 1 to " + MOST_WHEELS + " wheels";
            default -> null;
        };
    }

    private static long apart(LocalDate a, LocalDate b) {
        return Math.abs(ChronoUnit.DAYS.between(a, b));
    }
}
