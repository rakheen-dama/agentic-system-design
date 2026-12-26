package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Remark;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.DatesInText;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import com.agenticsystemdesign.memory.tidy.DeskList;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Two readers of the desk, played by code: one who doesn't read, and one who always knows the answer. */
final class PeopleAtTheDesk {

    /** A click that the desk offers. It throws {@link Refused} if the file says no. */
    private interface Click {

        void make();
    }

    private final Desk desk;
    private final DeskList list;
    private final FileQueries files;
    private final JdbcClient superuser;

    PeopleAtTheDesk(Desk desk, DeskList list, FileQueries files, JdbcClient superuser) {
        this.desk = desk;
        this.list = list;
        this.files = files;
        this.superuser = superuser;
    }

    /**
     * Settles every remark as it was filed, at the present house; an address is a new house, unless none is on file.
     * After the questions, all of it is taken back.
     */
    void careless(String customer, Runnable questions) {
        Runnable takeBack = remember(customer);
        try {
            for (Remark remark : files.today(customer).remarks()) {
                isMade(settle(customer, remark, remark.subject(), usualPlace(files.today(customer), remark.subject())));
            }
            questions.run();
        } finally {
            takeBack.run();
        }
    }

    /**
     * Always makes the click after which the file is right about most subjects, until none makes it better. None makes a
     * right line wrong, and a sentence is filed only where it tells the subject and the file has that wrong. What is still
     * open then is dismissed. Only what stands on the desk can be clicked: a change that nothing points at stays lost.
     * So does the news that something is gone: to strike the old fact would empty the line, but it was true once.
     */
    void perfect(String customer, Map<Subject, Key> now) {
        Set<Sentence> hasRead = new LinkedHashSet<>();
        Optional<Click> best = best(customer, now, hasRead);
        while (best.isPresent()) {
            best.get().make();
            best = best(customer, now, hasRead);
        }
        files.today(customer).remarks().forEach(remark -> desk.dismiss(remark.id()));
    }

    private Optional<Click> best(String customer, Map<Subject, Key> now, Set<Sentence> hasRead) {
        Set<Subject> before = rightOnes(files.today(customer), now);
        Map<Subject, Key> wrong = new EnumMap<>(now);
        wrong.keySet().removeAll(before);
        int most = before.size();
        Click best = null;
        Runnable takeBack = remember(customer);
        for (Click click : wrong.isEmpty() ? List.<Click>of() : clicks(customer, wrong, hasRead)) {
            try {
                Set<Subject> after = isMade(click) ? rightOnes(files.today(customer), now) : new HashSet<>();
                after.removeIf(subject -> wrong.containsKey(subject) && now.get(subject).isGone()
                        && files.today(customer).known(subject).isEmpty());
                if (after.size() > most && after.containsAll(before)) {
                    most = after.size();
                    best = click;
                }
            } finally {
                takeBack.run();
            }
        }
        return Optional.ofNullable(best);
    }

    /** Everything that the desk offers, for everything that it shows. @param hasRead the sentences it has shown so far */
    private List<Click> clicks(String customer, Map<Subject, Key> wrong, Set<Sentence> hasRead) {
        CustomerFile file = files.today(customer);
        List<Click> clicks = new ArrayList<>();
        List<Fact> facts = new ArrayList<>();
        List<DeskList.Waiting> onTheDesk = list.waiting().stream().filter(one -> one.customer().equals(customer)).toList();
        int last = Stream.concat(onTheDesk.stream().flatMap(one -> one.places().stream()).map(DeskList.Place::number),
                file.facts().stream().map(Fact::place).filter(Objects::nonNull)).max(Integer::compare).orElse(1);
        for (DeskList.Waiting waiting : onTheDesk) {
            waiting.endings().forEach(ending -> {
                facts.add(ending.fact());
                ending.ended().stream().filter(Fact::hasWords).forEach(ended -> hasRead.add(ended.sentence()));
            });
            for (DeskList.Open open : waiting.remarks()) {
                facts.addAll(open.facts());
                hasRead.add(open.remark().sentence());
                toldBy(open.remark().sentence(), wrong).forEach(subject -> places(file, subject, last).forEach(place ->
                        clicks.add(settle(customer, open.remark(), subject, place))));
            }
        }
        for (Fact fact : facts) {
            hasRead.add(fact.sentence());
            clicks.add(() -> desk.samePlace(fact.id()));
            clicks.add(() -> desk.strike(fact.id()));
        }
        for (Sentence sentence : hasRead) {
            toldBy(sentence, wrong).forEach(subject -> places(file, subject, last).forEach(place ->
                    clicks.add(() -> desk.point(customer, new Pointer(subject, sentence.id(), from(sentence), place)))));
        }
        // While something is announced, the desk takes nothing else on the subject: "strike that first".
        List<Click> second = List.copyOf(clicks);
        facts.stream().distinct().filter(fact -> fact.begins().isAfter(file.day())).forEach(announced ->
                second.forEach(click -> clicks.add(() -> {
                    desk.strike(announced.id());
                    click.make();
                })));
        return clicks;
    }

    private static List<Subject> toldBy(Sentence sentence, Map<Subject, Key> keys) {
        return keys.keySet().stream().filter(subject -> keys.get(subject).fits(sentence.text())).toList();
    }

    private static String usualPlace(CustomerFile file, Subject subject) {
        boolean another = subject == Subject.ADDRESS && file.now(subject).isPresent();
        return !subject.hasPlace() ? null : another ? "NEW" : String.valueOf(file.place());
    }

    /** The usual one, all that the desk names, and for an address the next one. */
    private static List<String> places(CustomerFile file, Subject subject, int last) {
        return !subject.hasPlace() ? Collections.singletonList(null) : Stream.concat(Stream.of(usualPlace(file, subject)),
                Stream.concat(IntStream.rangeClosed(1, last).mapToObj(String::valueOf),
                        subject == Subject.ADDRESS ? Stream.of("NEW") : Stream.empty())).distinct().toList();
    }

    private Click settle(String customer, Remark remark, Subject subject, String place) {
        return () -> desk.settle(remark.id(), files.today(customer).known(subject).map(Fact::id).orElse(null), subject,
                from(remark.sentence()), place);
    }

    /** "From 1 October": a person who reads it gives the day. */
    private static LocalDate from(Sentence sentence) {
        List<DatesInText.Found> dates = DatesInText.in(sentence.text(), sentence.on());
        return dates.size() == 1 && dates.getFirst().date().isAfter(sentence.on()) ? dates.getFirst().date() : null;
    }

    private static boolean isMade(Click click) {
        try {
            click.make();
            return true;
        } catch (Refused e) {
            return false;
        }
    }

    /** What to run to have the customer's file as it is now. No login of the app can do that. */
    private Runnable remember(String customer) {
        String facts = rows("fact", customer);
        String remarks = rows("remark", customer);
        return () -> {
            superuser.sql("""
                    update remark r set place = o.place, settled_at = o.settled_at, settled_by = o.settled_by
                    from json_populate_recordset(null::remark, ?::json) o where o.remark_id = r.remark_id""")
                    .param(remarks).update();
            superuser.sql("delete from fact where customer_id = ? and fact_id not in (select fact_id "
                    + "from json_populate_recordset(null::fact, ?::json))").params(customer, facts).update();
            superuser.sql("""
                    update fact f set place = o.place, seen_at = o.seen_at, struck_at = o.struck_at
                    from json_populate_recordset(null::fact, ?::json) o where o.fact_id = f.fact_id""").param(facts)
                    .update();
        };
    }

    private String rows(String table, String customer) {
        return superuser.sql("select coalesce(json_agg(t), '[]')::text from " + table + " t where customer_id = ?")
                .param(customer).query(String.class).single();
    }

    static int right(CustomerFile file, Map<Subject, Key> now) {
        return rightOnes(file, now).size();
    }

    private static Set<Subject> rightOnes(CustomerFile file, Map<Subject, Key> now) {
        return now.keySet().stream().filter(subject -> now.get(subject).isRight(file.known(subject)
                .map(fact -> fact.sentence().text()).orElse(null))).collect(Collectors.toCollection(HashSet::new));
    }
}
