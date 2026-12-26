package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Remark;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.tidy.Desk;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Two readers of the desk, played by code: one who doesn't read, and one who always knows the answer. */
final class PeopleAtTheDesk {

    private final Desk desk;
    private final FileQueries files;
    private final JdbcClient superuser;

    PeopleAtTheDesk(Desk desk, FileQueries files, JdbcClient superuser) {
        this.desk = desk;
        this.files = files;
        this.superuser = superuser;
    }

    /**
     * Settles every remark as it was filed, at the present house; an address is a new house, unless none is on file.
     * After the questions, all of it is taken back.
     */
    void careless(String customer, Runnable questions) {
        List<Runnable> undo = new ArrayList<>();
        for (Remark remark : files.today(customer).remarks()) {
            settle(customer, remark, remark.subject(), usualPlace(customer, remark.subject())).ifPresent(fact -> undo.add(() -> takeBack(fact, remark)));
        }
        questions.run();
        undo.reversed().forEach(Runnable::run);
    }

    /** Clicks only if the key says that the file gets better by it. */
    void perfect(String customer, Map<Subject, Key> now) {
        for (Fact fact : files.today(customer).facts()) {
            boolean endedSomething = files.today(customer).facts().stream()
                    .anyMatch(other -> other.endedBy() != null && other.endedBy() == fact.id());
            int before = right(files.today(customer), now);
            if (endedSomething && fact.hasWords()) {
                desk.strike(fact.id());
                if (right(files.today(customer), now) <= before) {
                    superuser.sql("update fact set struck_at = null where fact_id = ?").param(fact.id()).update();
                }
            }
        }
        for (Remark remark : files.today(customer).remarks()) {
            boolean better = Stream.concat(Stream.of(remark.subject()), Stream.of(Subject.values())).distinct()
                    .anyMatch(subject -> isBetter(customer, remark, subject, usualPlace(customer, subject), now)
                            || subject == Subject.ADDRESS && isBetter(customer, remark, subject, presentPlace(customer), now));
            if (!better) {
                desk.dismiss(remark.id());
            }
        }
    }

    private boolean isBetter(String customer, Remark remark, Subject subject, String place, Map<Subject, Key> now) {
        int before = right(files.today(customer), now);
        Optional<Long> fact = settle(customer, remark, subject, place);
        if (fact.isPresent() && right(files.today(customer), now) <= before) {
            takeBack(fact.get(), remark);
            return false;
        }
        return fact.isPresent();
    }

    private String usualPlace(String customer, Subject subject) {
        boolean another = subject == Subject.ADDRESS && files.today(customer).now(subject).isPresent();
        return !subject.hasPlace() ? null : another ? "NEW" : presentPlace(customer);
    }

    private String presentPlace(String customer) {
        return String.valueOf(files.today(customer).place());
    }

    private Optional<Long> settle(String customer, Remark remark, Subject subject, String place) {
        CustomerFile file = files.today(customer);
        try {
            return Optional.of(desk.settle(remark.id(), file.known(subject).map(Fact::id).orElse(null), subject, null,
                    place));
        } catch (Refused e) {
            return Optional.empty();
        }
    }

    private void takeBack(long fact, Remark remark) {
        desk.strike(fact);
        superuser.sql("update remark set settled_at = null where remark_id = ?").param(remark.id()).update();
    }

    static int right(CustomerFile file, Map<Subject, Key> now) {
        return (int) now.entrySet().stream().filter(key -> isRight(file, key.getKey(), key.getValue())).count();
    }

    static boolean isRight(CustomerFile file, Subject subject, Key key) {
        return file.known(subject).map(fact -> !key.isNone() && key.fits(fact.sentence().text())).orElse(key.isNone());
    }
}
