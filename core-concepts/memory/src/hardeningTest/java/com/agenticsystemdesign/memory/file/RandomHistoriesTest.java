package com.agenticsystemdesign.memory.file;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.forget.ForgetPreview;
import com.agenticsystemdesign.memory.forget.ForgetPreview.Fate;
import com.agenticsystemdesign.memory.forget.Forgetting;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/**
 * Any order of clicks and messages, also silly ones, against an oracle without periods and ends. Decided for each day
 * from the list of statements, in plain words: the piano stands at the last place that has begun, and a subject says
 * what was learned last among the statements that weren't taken back, belong to that place, and whose own day has come.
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
    private int today;
    private int looked;

    @Test
    void theViewAgreesWithAnOracleThatDecidesDayByDay() {
        Map<String, Integer> events = new HashMap<>();
        for (int history = 0; history < 300; history++) {
            Random random = new Random(7_000 + history);
            begin();
            for (int left = 6 + random.nextInt(8); left > 0; left--) {
                today += random.nextInt(31);
                clock.set(FIRST.plusDays(today).atTime(8, 0).plusMinutes(60 - left).toInstant(ZoneOffset.UTC)
                        .toString());
                events.merge(oneEvent(random), 1, Integer::sum);
                compareEveryDay("history " + history);
            }
        }
        assertThat(events).as("every kind of event came up often").allSatisfy((kind, count) ->
                assertThat(count).as(kind).isGreaterThan(100)).containsKeys("tell", "strike", "forget", "same place");
        assertThat(looked).isGreaterThan(100_000);
    }

    @Test
    void aFactToldAndStruckAgainWasNeverThere() {
        for (int history = 0; history < 300; history++) {
            Random random = new Random(9_000 + history);
            begin();
            for (int i = 0; i < 6; i++) {
                today += random.nextInt(31);
                tell(random);
            }
            CustomerFile before = files.file(customer, FIRST);
            tell(random);
            List<Statement> live = said.stream().filter(one -> one.fact > lastFact(before)).toList();
            assertThat(live).isNotEmpty();
            live.forEach(one -> desk.strike(one.fact));
            assertThat(files.file(customer, FIRST).facts()).as("history " + history).isEqualTo(before.facts());
        }
    }

    private static long lastFact(CustomerFile file) {
        return file.facts().getLast().id();
    }

    private void begin() {
        customer = customer("Somebody");
        said = new ArrayList<>();
        words = new HashSet<>();
        today = 0;
        clock.set("2027-12-31T00:00:00Z");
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
        int places = said.stream().filter(one -> one.place != null).mapToInt(one -> one.place).max().orElse(1);
        for (Subject subject : subjects) {
            Statement one = new Statement();
            one.subject = subject;
            one.sentence = sentence;
            one.start = start;
            one.place = !subject.hasPlace() ? null : subject == Subject.ADDRESS && random.nextDouble() < .7 ? places + 1
                    : (Integer) (1 + random.nextInt(places));
            one.fact = writer.of(customer, db -> FactWriter.addFact(db, customer, subject, sentence,
                    FIRST.plusDays(start), one.place));
            said.add(one);
        }
    }

    private void samePlace(Statement address) {
        int place = address.place;
        if (place == 1) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> desk.samePlace(address.fact))
                    .isInstanceOf(Refused.class);
            return;
        }
        desk.samePlace(address.fact);
        int before = said.stream().filter(one -> one.subject == Subject.ADDRESS && !one.struck && one.place < place)
                .mapToInt(one -> one.place).max().orElse(1);
        said.stream().filter(one -> one.place != null && one.place == place).forEach(one -> one.place = before);
    }

    private void forget(Subject subject) {
        ForgetPreview preview = forgetting.preview(customer, subject);
        forgetting.confirm(customer, subject, preview.hash(), preview.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT));
        Set<Long> gone = new HashSet<>(words);
        said.stream().filter(one -> one.subject != subject && !one.struck).forEach(one -> gone.remove(one.sentence));
        said.stream().filter(one -> one.subject == subject).forEach(one -> gone.add(one.sentence));
        words.removeAll(gone);
    }

    private void compareEveryDay(String history) {
        CustomerFile file = files.file(customer, FIRST);
        for (int day = 0; day < today + 90; day += 3) {
            LocalDate date = FIRST.plusDays(day);
            CustomerFile then = new CustomerFile(customer, file.name(), date, file.facts(), List.of(), 0, 0);
            Map<Subject, Long> oracle = new EnumMap<>(Subject.class);
            Map<Subject, Long> view = new EnumMap<>(Subject.class);
            for (Subject subject : SUBJECTS) {
                looked++;
                assertThat(file.facts().stream().filter(fact -> fact.subject() == subject && fact.everHolds()
                        && fact.holdsOn(date)).count()).as("two facts on one day").isLessThanOrEqualTo(1);
                oracle.put(subject, oracle(subject, day));
                view.put(subject, then.known(subject).map(fact -> fact.sentence().id()).orElse(null));
            }
            assertThat(view).as(history + " on " + date).isEqualTo(oracle);
        }
    }

    private Long oracle(Subject subject, int day) {
        int standsAt = said.stream().filter(one -> one.subject == Subject.ADDRESS && !one.struck && one.start <= day)
                .mapToInt(one -> one.place).max().orElse(1);
        return said.stream().filter(one -> one.subject == subject && !one.struck && one.start <= day
                        && (one.place == null || one.place == standsAt)).reduce((first, second) -> second)
                .map(one -> words.contains(one.sentence) ? one.sentence : null).orElse(null);
    }
}
