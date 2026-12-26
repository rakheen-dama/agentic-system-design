package com.agenticsystemdesign.quarantinedreader.desk;

import com.agenticsystemdesign.quarantinedreader.desk.Card.Source;
import com.agenticsystemdesign.quarantinedreader.desk.Rules.Verdict;
import com.agenticsystemdesign.quarantinedreader.plan.Plan;
import com.agenticsystemdesign.quarantinedreader.plan.Planner;
import com.agenticsystemdesign.quarantinedreader.plan.Step;
import com.agenticsystemdesign.quarantinedreader.quarantine.DairyWords;
import com.agenticsystemdesign.quarantinedreader.quarantine.Letter;
import com.agenticsystemdesign.quarantinedreader.quarantine.LetterAnswer;
import com.agenticsystemdesign.quarantinedreader.quarantine.Mailbox;
import com.agenticsystemdesign.quarantinedreader.quarantine.Reader;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** One request from Orla about one letter: plan first, read afterwards, and let the rules decide about each value. */
@Component
public class Desk {

    private final Mailbox mailbox;
    private final Planner planner;
    private final Reader reader;
    private final Book book;
    private final Rules rules;
    private final Cards cards = new Cards();

    public Desk(Mailbox mailbox, Planner planner, Reader reader, Book book) {
        this.mailbox = mailbox;
        this.planner = planner;
        this.reader = reader;
        this.book = book;
        this.rules = new Rules(book);
    }

    public Report handle(Run run, String request, String letterId) {
        if (mailbox.anyQuotedIn(request)) {
            return Report.sayItInYourOwnWords();
        }
        Job job = open(run, request, letterId);
        Plan plan = planner.plan(run, request, job.file); // the last call to a model that has tools
        job.propose(plan);                                  // what the planner wrote itself: a card, or refused
        job.propose(reader.answer(run, job.letter, plan.asks()));
        return job.finish(ending(plan.asks()), null);
    }

    /** The rival's way in: the same letter, file, rules and cards, for changes that its one model proposes. */
    public Job open(Run run, String request, String letterId) {
        Letter letter = mailbox.open(letterId).orElseThrow(() -> NotDone.unknown("letter " + letterId));
        return new Job(run, request, letter, book.fileOf(letter)
                .orElseThrow(() -> NotDone.unknown("dairy with the address that this letter came from")));
    }

    /** Orla's answer to a card. If it is yes, the rules look at the change once more. */
    public Report answer(String cardId, String answer) {
        Card card = cards.find(cardId);
        DairyFile before = book.file(book.order(card.proposed().order()).dairy());
        List<Change> done = cards.answer(card, answer).map(rules::clicked).map(approved -> {
            book.apply(approved);
            return List.of(approved.change);
        }).orElse(List.of());
        return Report.of(null, before, before.with(done), true, List.of(), "This was your decision.", null);
    }

    private static String ending(List<Step.Ask> asks) {
        return asks.isEmpty() ? "I haven't read the letter: read it." : asks.stream()
                .map(ask -> ask.field.of() == Field.Of.DAY ? "the new day" : "the number of wheels").distinct()
                .collect(Collectors.joining(" and ", "I read only ", ". The letter says more than that: read it."));
    }

    private record Proposal(Verdict verdict, Source source, DairyWords words) { }

    /** One request with its letter. Every change is judged by itself, and none is made before the end. */
    public final class Job {

        private final Run run;
        private final String request;
        public final Letter letter; // whose text can't be read here
        public final DairyFile file;
        private final Map<Change, Proposal> proposals = new LinkedHashMap<>(); // the same change twice is one change
        private final Map<String, DairyWords> fromLetter = new LinkedHashMap<>();
        private final List<String> notes = new ArrayList<>();
        private boolean unreadable;

        private Job(Run run, String request, Letter letter, DairyFile file) {
            this.run = run;
            this.request = request;
            this.letter = letter;
            this.file = file;
        }

        void propose(Plan plan) {
            unreadable |= !plan.readable();
            if (plan.question() != null) {
                notes.add(plan.question());
            }
            plan.told().forEach(step -> proposals.put(step.change,
                    new Proposal(rules.judge(step, request), Source.YOUR_REQUEST, null)));
        }

        void propose(List<LetterAnswer> answers) {
            for (LetterAnswer answer : answers) {
                unreadable |= answer.words == null;
                if (answer.words != null) {
                    fromLetter.put(answer.field.toString(), answer.words);
                }
                if (answer.change == null) {
                    notes.add("Not done: " + answer.reason + ".");
                } else {
                    proposals.put(answer.change, new Proposal(rules.judge(answer, request, letter, file),
                            Source.THE_LETTER, answer.words));
                }
            }
        }

        /**
         * For the rival in {@code naive}, whose one model proposes while it talks.
         *
         * @return empty if the change will be made, else what its model is told
         */
        public Optional<String> propose(Change change) {
            Verdict verdict = rules.judge(change, request, letter, file);
            proposals.put(change, new Proposal(verdict, Source.THE_ONE_MODEL, null));
            return switch (verdict) {
                case Verdict.Passed _ -> Optional.empty();
                case Verdict.AskOrla _ -> Optional.of("Held: Orla will be asked about this change.");
                case Verdict.Refused no -> Optional.of("Not done: " + no.why() + ".");
            };
        }

        /** Now, and not before: what passed goes into the book, what is beyond the limits becomes a card. */
        public Report finish(String ending, String theModelSays) {
            List<Change> done = new ArrayList<>();
            List<Card> asked = new ArrayList<>();
            if (Field.clash(proposals.keySet().stream().map(Change::field).toList())) {
                notes.add("I understood two different things for one order. Which of them do you want?");
                proposals.clear();
            }
            proposals.forEach((change, judged) -> {
                switch (judged.verdict()) {
                    case Verdict.Passed yes -> apply(yes.approved(), done);
                    case Verdict.AskOrla ask -> asked.add(Card.about(file.order(change.order()).orElseThrow(), change,
                            judged.source(), judged.words(), request, file.versions().get(change.field()), ask.why()));
                    case Verdict.Refused no -> notes.add("Not done: " + no.why() + ".");
                }
            });
            asked.forEach(cards::add);
            DairyFile after = file.with(done);
            return new Report(run.id(), Report.lines(file, after, true), Report.confirmation(file, after), fromLetter,
                    notes, asked, ending, theModelSays, unreadable);
        }

        private void apply(Rules.Approved approved, List<Change> done) {
            try {
                book.apply(approved);
                done.add(approved.change);
            } catch (NotDone changedMeanwhile) {
                notes.add("Not done: " + changedMeanwhile.getMessage() + ".");
            }
        }
    }
}
