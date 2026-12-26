package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.answer.Answer;
import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.exam.ExamSet.Customer;
import com.agenticsystemdesign.memory.exam.ExamSet.Kind;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.exam.Grader.Grade;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.Schema;
import com.agenticsystemdesign.memory.log.MessageLog;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.read.Reader;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.run.Run;
import com.agenticsystemdesign.memory.run.Runs;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Asks every version the same questions about the same customers. */
final class Exam {

    enum Version {
        PLAIN_NOTES("Plain notes, no dates"), WHOLE_RECORD("The whole record in one careful prompt"),
        FILE("The file, nobody at the desk"), FILE_CARELESS("... a careless reader at the desk"),
        FILE_PERFECT("... a perfect reader at the desk");

        final String title;

        Version(String title) {
            this.title = title;
        }

        boolean isFile() {
            return ordinal() >= FILE.ordinal();
        }
    }

    /** What the file says about a subject with a key: LOST means that nothing says so. */
    enum Reading { RIGHT, ENDED_BY_MISTAKE, ONLY_A_REMARK, LOST }

    record Cost(int calls, double seconds, double usd, long inputTokens) {

        static Cost of(Run... runs) {
            return Stream.of(runs).map(run -> new Cost(run.totals().calls(), sum(run, "latencyMs") / 1000,
                            run.totals().costUsd(), (long) sum(run, "inputTokens")))
                    .reduce(new Cost(0, 0, 0, 0), (a, b) -> new Cost(a.calls + b.calls, a.seconds + b.seconds,
                            a.usd + b.usd, a.inputTokens + b.inputTokens));
        }

        private static double sum(Run run, String field) {
            return run.trace().stream().map(event -> event.data().get(field)).filter(Objects::nonNull)
                    .mapToDouble(value -> ((Number) value).doubleValue()).sum();
        }
    }

    /** @param flagged an open remark on the subject of a cited sentence: somebody might notice */
    record Answered(Version version, String customer, String question, Kind kind, Grade grade, boolean flagged,
                    String shown, List<String> cited, Cost cost) { }

    record Read(Version version, String customer, Subject subject, Reading reading, String says) { }

    /** What was paid before the first question: notes, or reading and the tidy-up. */
    record Prepared(Version version, String customer, int messages, Cost cost) { }

    record Tools(MessageLog log, FileQueries files, Reader reader, TidyUp tidyUp, AnswerStep answers,
                 WholeRecord wholeRecord, PlainNotes plainNotes, Runs runs, PeopleAtTheDesk people) { }

    private final Tools tools;
    private final Duration pause;
    private final Results results;

    /** @param pause before a failed call is made again */
    Exam(Tools tools, Duration pause, Results results) {
        this.tools = tools;
        this.pause = pause;
        this.results = results;
    }

    /** @param register makes a customer without messages, and returns their id */
    void sit(ExamSet set, List<Version> versions, Function<String, String> register) {
        for (Customer customer : set.customers()) {
            List<Version> left = versions.stream().filter(version -> !results.isDone(version, customer)).toList();
            if (left.isEmpty()) {
                continue;
            }
            String id = register.apply(customer.name());
            customer.messages().forEach(letter -> tools.log().post(id, tools.log().time(letter.on().toString()),
                    letter.text()));
            if (left.contains(Version.PLAIN_NOTES)) {
                prepare(Version.PLAIN_NOTES, customer, run -> tools.plainNotes().remember(run, id,
                        tools.log().all(id, set.today())));
                askAll(Version.PLAIN_NOTES, customer, id);
            }
            if (left.contains(Version.WHOLE_RECORD)) {
                askAll(Version.WHOLE_RECORD, customer, id);
            }
            if (left.stream().anyMatch(Version::isFile)) {
                sitWithTheFile(customer, id, left);
            }
        }
    }

    private void sitWithTheFile(Customer customer, String id, List<Version> left) {
        prepare(Version.FILE, customer, run -> tools.reader().readAll(run, id),
                run -> tools.tidyUp().run(run, tools.files().today(id)));
        if (left.contains(Version.FILE)) {
            askTheFile(Version.FILE, customer, id);
        }
        if (left.contains(Version.FILE_CARELESS)) {
            Runnable undo = tools.people().careless(id);
            askTheFile(Version.FILE_CARELESS, customer, id);
            undo.run();
        }
        if (left.contains(Version.FILE_PERFECT)) {
            tools.people().perfect(id, customer.now());
            askTheFile(Version.FILE_PERFECT, customer, id);
        }
    }

    private void askTheFile(Version version, Customer customer, String id) {
        CustomerFile file = tools.files().today(id);
        customer.now().forEach((subject, key) -> results.save(new Read(version, customer.name(), subject,
                reading(file, subject, key), file.known(subject).map(fact -> fact.sentence().text()).orElse(null))));
        askAll(version, customer, id);
    }

    static Reading reading(CustomerFile file, Subject subject, ExamSet.Key key) {
        if (PeopleAtTheDesk.isRight(file, subject, key)) {
            return Reading.RIGHT;
        }
        if (file.facts().stream().anyMatch(fact -> fact.subject() == subject && fact.hasWords()
                && fact.hasEndedBy(file.day()) && key.fits(fact.sentence().text()))) {
            return Reading.ENDED_BY_MISTAKE;
        }
        return file.remarks().stream().anyMatch(remark -> remark.subject() == subject
                && key.fits(remark.sentence().text())) ? Reading.ONLY_A_REMARK : Reading.LOST;
    }

    private void askAll(Version version, Customer customer, String id) {
        for (Question question : customer.questions()) {
            if (!results.isAnswered(version, customer, question)) {
                Run run = tools.runs().start();
                CustomerFile file = tools.files().today(id);
                Answer answer = patiently(() -> ask(version, run, file, question.q()));
                results.save(new Answered(version, customer.name(), question.q(), question.kind(),
                        Grader.grade(question.key(), answer), version.isFile() && isFlagged(file, answer),
                                answer.text(),
                        answer.sentences().stream().map(Sentence::text).toList(), Cost.of(run)));
            }
        }
    }

    private Answer ask(Version version, Run run, CustomerFile file, String question) {
        return switch (version) {
            case PLAIN_NOTES -> askTheNotes(run, file, question);
            case WHOLE_RECORD -> tools.wholeRecord().answer(run, file,
                    tools.log().all(file.customerId(), file.day()), question);
            case FILE, FILE_CARELESS, FILE_PERFECT -> tools.answers().answer(run, file, question);
        };
    }

    /** With the module's own answer prompt, so that only the notes differ. */
    private Answer askTheNotes(Run run, CustomerFile file, String question) {
        List<String> notes = tools.plainNotes().notes(file.customerId());
        List<Sentence> numbered = IntStream.range(0, notes.size())
                .mapToObj(i -> new Sentence(i + 1, file.day(), notes.get(i))).toList();
        String prompt = AnswerStep.prompt(file, "What you remember about the customer:\n" + numbered.stream()
                .map(note -> "[" + note.id() + "] " + note.text()).collect(Collectors.joining("\n")), question,
                "Give the numbers");
        return tools.answers().ask(run, ModelRequest.of("answer", AnswerStep.SYSTEM, prompt, 120,
                new Schema().list("lines", "integer", 4).field("known", "boolean").field("answer", "string")),
                        numbered, List.of());
    }

    static boolean isFlagged(CustomerFile file, Answer answer) {
        Set<Subject> subjects = file.facts().stream().filter(fact -> answer.sentences().contains(fact.sentence()))
                .map(Fact::subject).collect(Collectors.toSet());
        return file.remarks().stream().anyMatch(remark -> subjects.contains(remark.subject()));
    }

    @SafeVarargs
    private void prepare(Version version, Customer customer, Function<Run, Object>... work) {
        Run[] runs = Stream.of(work).map(one -> {
            Run run = tools.runs().start();
            patiently(() -> one.apply(run));
            return run;
        }).toArray(Run[]::new);
        results.save(new Prepared(version, customer.name(), customer.messages().size(), Cost.of(runs)));
    }

    /** Four tries. Then it gives up, and nothing is counted: the results so far are saved for the next time. */
    private <T> T patiently(Supplier<T> call) {
        for (int attempt = 1; ; attempt++) {
            try {
                results.refuseOverTheCap();
                return call.get();
            } catch (ModelException e) {
                if (attempt == 4 || e.kind() == ModelException.Kind.REJECTED) {
                    throw e;
                }
                sleep();
            }
        }
    }

    private void sleep() {
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
