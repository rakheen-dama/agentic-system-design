package com.agenticsystemdesign.memory.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.forget.ForgetPreview;
import com.agenticsystemdesign.memory.forget.ForgetPreview.Fate;
import com.agenticsystemdesign.memory.forget.Forgetting;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/**
 * Any order of clicks and messages, also silly ones, against an oracle without periods and ends. Decided for each day
 * from the list of statements, in plain words: the piano stands at the last place that has begun, and a subject says
 * what was learned last among the statements that weren't taken back, belong to that place, and whose own day has come.
 * What a click at the desk does or refuses is worked out from the same days.
 */
class RandomHistoriesTest extends WithDatabase {

    private static final LocalDate FIRST = LocalDate.of(2026, 1, 1);
    private static final List<Subject> SUBJECTS =
            List.of(Subject.ADDRESS, Subject.ACCESS, Subject.PARKING, Subject.TIMES);

    @Autowired @Qualifier("writer") private Tx writer;
    @Autowired private Desk desk;
    @Autowired private Forgetting forgetting;

    /** What was said, when it holds from, and at which place; struck: it was taken back. */
    private static final class Statement {
        long fact;
        Subject subject;
        long sentence;
        int start;
        Integer place;
        boolean struck;
    }

    private String customer;
    private List<Statement> said;
    private Set<Long> words;
    private Map<Long, Integer> saidOn;
    private Map<Subject, Long> seals;
    private int today;
    private int minute;
    private int looked;

    @Test
    void theViewAgreesWithAnOracleThatDecidesDayByDay() {
        Map<String, Integer> events = new HashMap<>();
        for (int history = 0; history < 300; history++) {
            Random random = new Random(7_000 + history);
            begin();
            for (int left = 6 + random.nextInt(8); left > 0; left--) {
                daysPass(random);
                events.merge(oneEvent(random), 1, Integer::sum);
                assertThat(inTheFile()).as("history " + history).isEqualTo(oracle());
            }
        }
        assertThat(events).as("every kind of event came up often").allSatisfy((kind, count) ->
                assertThat(count).as(kind).isGreaterThan(100))
                .containsKeys("tell", "strike", "forget", "same place", "point", "point: refused");
        assertThat(looked).as("facts with a first day, a last one, and what ended them").isGreaterThan(5_000);
    }

    @Test
    void aFactToldOrFiledAndStruckAgainWasNeverThere() {
        int filed = 0;
        for (int history = 0; history < 300; history++) {
            Random random = new Random(9_000 + history);
            begin();
            for (int i = 0; i < 6; i++) {
                daysPass(random);
                tell(random);
            }
            CustomerFile before = files.file(customer, FIRST);
            int told = said.size();
            if (history % 2 == 0) {
                tell(random);
            } else {
                point(random);
            }
            List<Statement> live = said.subList(told, said.size());
            filed += live.size();
            live.forEach(one -> desk.strike(one.fact));
            assertThat(files.file(customer, FIRST).facts()).as("history " + history).isEqualTo(before.facts());
        }
        assertThat(filed).isGreaterThan(200);
    }

    private void begin() {
        customer = customer("Somebody");
        said = new ArrayList<>();
        words = new HashSet<>();
        saidOn = new HashMap<>();
        seals = new EnumMap<>(Subject.class);
        today = 0;
        minute = 0;
    }

    private void daysPass(Random random) {
        today += random.nextInt(31);
        clock.set(FIRST.plusDays(today).atTime(8, 0).plusMinutes(++minute).toInstant(ZoneOffset.UTC).toString());
    }

    private String oneEvent(Random random) {
        double kind = random.nextDouble();
        List<Statement> live = said.stream().filter(one -> !one.struck && words.contains(one.sentence)).toList();
        List<Statement> addresses = live.stream().filter(one -> one.subject == Subject.ADDRESS).toList();
        if (kind < .15 && !live.isEmpty()) {
            Statement one = live.get(random.nextInt(live.size()));
            desk.strike(one.fact);
            one.struck = true;
            return "strike";
        }
        if (kind < .25 && !words.isEmpty()) {
            forget(SUBJECTS.get(random.nextInt(4)));
            return "forget";
        }
        if (kind < .40 && !addresses.isEmpty()) {
            samePlace(addresses.get(random.nextInt(addresses.size())));
            return "same place";
        }
        if (kind < .60 && !words.isEmpty()) {
            return point(random) ? "point" : "point: refused";
        }
        tell(random);
        return "tell";
    }

    private void tell(Random random) {
        List<Subject> subjects = random.nextDouble() < .2 ? List.of(Subject.ADDRESS, SUBJECTS.get(1
                + random.nextInt(3)))
                : List.of(List.of(Subject.ADDRESS, Subject.ADDRESS, Subject.ADDRESS, Subject.ACCESS, Subject.ACCESS,
                        Subject.PARKING, Subject.TIMES).get(random.nextInt(7)));
        double when = random.nextDouble();
        int start = when < .6 ? today : when < .8 ? Math.max(0, today - 1 - random.nextInt(40))
                : today + 1 + random.nextInt(40);
        log.post(customer, clock.instant(), "This is one of their many statements.");
        superuser().sql("update message set state = 'READ' where customer_id = ?").param(customer).update();
        long sentence = superuser().sql("select max(sentence_id) from sentence").query(Long.class).single();
        words.add(sentence);
        saidOn.put(sentence, today);
        int places = places();
        for (Subject subject : subjects) {
            Statement one = new Statement();
            one.subject = subject;
            one.sentence = sentence;
            one.start = start;
            one.place = !subject.hasPlace() ? null : subject == Subject.ADDRESS && random.nextDouble() < .7 ? places + 1
                    : (Integer) (1 + random.nextInt(places));
            one.fact = writer.inTransaction(customer, db -> FactWriter.addFact(db, customer, subject, sentence,
                    FIRST.plusDays(start), one.place));
            said.add(one);
        }
    }

    /** A click at the desk, often without a day, and sometimes on what is there already. */
    private boolean point(Random random) {
        Statement one = new Statement();
        one.subject = SUBJECTS.get(random.nextInt(4));
        List<Long> sentences = words.stream().sorted().toList();
        one.sentence = sentences.get(random.nextInt(sentences.size()));
        boolean isNew = one.subject == Subject.ADDRESS && random.nextBoolean();
        one.place = !one.subject.hasPlace() ? null : isNew ? places() + 1 : (Integer) (1 + random.nextInt(places()));
        Integer from = random.nextDouble() < .7 ? null : Math.max(0, today - 20 + random.nextInt(60));

        List<Run> replaced = runs().stream().filter(run -> run.said().subject == one.subject && (one.place == null
                || run.said().place.equals(one.place)
                || one.subject == Subject.ADDRESS && run.said().place < one.place)).toList();
        int house = one.place == null || one.place == 1 ? 0 : live()
                .filter(address -> address.subject == Subject.ADDRESS && address.place.equals(one.place))
                .mapToInt(address -> address.start).min().orElse(-1);
        int begun = replaced.stream().mapToInt(Run::from).filter(day -> day <= today).max().orElse(0);
        one.start = from != null ? from : Math.max(saidOn.get(one.sentence), Math.max(house, begun));
        String no = null;
        if (house < 0 && one.subject != Subject.ADDRESS) {
            no = "there is no place";
        } else if (replaced.stream().anyMatch(run -> run.from() > today && words.contains(run.said().sentence))) {
            no = "strike that first";
        } else if (one.sentence <= seals.getOrDefault(one.subject, 0L)) {
            no = "said_after_the_forget";
        } else if (live().anyMatch(other -> other.sentence == one.sentence && other.subject == one.subject
                && other.start == one.start
                && (one.subject == Subject.ADDRESS || Objects.equals(other.place, one.place)))) {
            no = "on file already";
        } else {
            said.add(one);
            if (runs().stream().noneMatch(run -> run.said() == one)) {
                said.remove(one);
                no = "it would hold on no day";
            }
        }
        Pointer click = new Pointer(one.subject, one.sentence, from == null ? null : FIRST.plusDays(from),
                isNew ? "NEW" : one.place == null ? null : one.place.toString());
        if (no != null) {
            assertThatThrownBy(() -> desk.point(customer, click)).hasMessageContaining(no);
            return false;
        }
        one.fact = desk.point(customer, click);
        return true;
    }

    private int places() {
        return said.stream().filter(one -> one.place != null).mapToInt(one -> one.place).max().orElse(1);
    }

    private void samePlace(Statement address) {
        int place = address.place;
        if (place == 1) {
            assertThatThrownBy(() -> desk.samePlace(address.fact)).isInstanceOf(Refused.class);
            return;
        }
        int before = said.stream().filter(one -> one.subject == Subject.ADDRESS && !one.struck && one.place < place)
                .mapToInt(one -> one.place).max().orElse(1);
        if (live().anyMatch(one -> one.subject.goesWithTheHouse() && one.place == place && words.contains(one.sentence)
                && live().anyMatch(other -> other.subject == one.subject && other.place == before
                        && other.sentence == one.sentence && other.start == one.start))) {
            assertThatThrownBy(() -> desk.samePlace(address.fact)).hasMessageContaining("on file for both places");
            return;
        }
        desk.samePlace(address.fact);
        said.stream().filter(one -> one.place != null && one.place == place).forEach(one -> one.place = before);
    }

    private void forget(Subject subject) {
        ForgetPreview preview = forgetting.preview(customer, subject);
        forgetting.confirm(customer, subject, preview.hash(), preview.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT));
        Set<Long> gone = new HashSet<>(words);
        said.stream().filter(one -> one.subject != subject && !one.struck).forEach(one -> gone.remove(one.sentence));
        said.stream().filter(one -> one.subject == subject).forEach(one -> gone.add(one.sentence));
        words.removeAll(gone);
        seals.put(subject, saidOn.keySet().stream().max(Comparator.naturalOrder()).orElseThrow());
    }

    // ── The two sides ────────────────────────────────────────────────

    /** The days on which a statement is what its subject says; until: the first day on which it no longer is. */
    private record Run(Statement said, int from, Integer until) { }

    /** Only a day on which something begins can change anything. */
    private List<Run> runs() {
        List<Run> runs = new ArrayList<>();
        List<Integer> days = live().map(one -> one.start).distinct().sorted().toList();
        for (Subject subject : SUBJECTS) {
            Statement says = null;
            int since = 0;
            for (int day : days) {
                Statement next = says(subject, day);
                if (next != says) {
                    if (says != null) {
                        runs.add(new Run(says, since, day));
                    }
                    says = next;
                    since = day;
                }
            }
            if (says != null) {
                runs.add(new Run(says, since, null));
            }
        }
        return runs;
    }

    private Statement says(Subject subject, int day) {
        int standsAt = live().filter(one -> one.subject == Subject.ADDRESS && one.start <= day)
                .mapToInt(one -> one.place).max().orElse(1);
        return live().filter(one -> one.subject == subject && one.start <= day
                && (one.place == null || one.place == standsAt)).reduce((first, second) -> second).orElse(null);
    }

    private Stream<Statement> live() {
        return said.stream().filter(one -> !one.struck);
    }

    /** Of those that begin on its last day, at its place or as the address of a later one, the first we heard of. */
    private Statement endedBy(Run run) {
        Statement ended = run.said();
        return live().filter(one -> one.start == run.until() && (one.subject == ended.subject
                && Objects.equals(one.place, ended.place) && said.indexOf(one) > said.indexOf(ended)
                || one.subject == Subject.ADDRESS && ended.place != null && one.place > ended.place))
                .findFirst().orElseThrow();
    }

    private Map<Long, String> oracle() {
        return runs().stream().collect(Collectors.toMap(run -> run.said().fact, run -> line(run.said().subject,
                words.contains(run.said().sentence) ? run.said().sentence : null, FIRST.plusDays(run.from()),
                run.until() == null ? null : FIRST.plusDays(run.until()),
                run.until() == null ? null : endedBy(run).fact)));
    }

    private Map<Long, String> inTheFile() {
        List<Fact> facts = files.file(customer, FIRST).facts().stream().filter(Fact::everHolds).toList();
        looked += facts.size();
        return facts.stream().collect(Collectors.toMap(Fact::id, fact -> line(fact.subject(),
                fact.hasWords() ? fact.sentence().id() : null, fact.begins(), fact.ends(), fact.endedBy())));
    }

    private static String line(Subject subject, Long sentence, LocalDate from, LocalDate until, Long endedBy) {
        return "%s: sentence %s from %s until %s, ended by %s".formatted(subject, sentence, from, until, endedBy);
    }
}
