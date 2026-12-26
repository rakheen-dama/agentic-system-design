package com.agenticsystemdesign.memory.forget;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.CONTACT;
import static com.agenticsystemdesign.memory.file.Subject.PARKING;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static com.agenticsystemdesign.memory.file.Subject.TIMES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.forget.ForgetPreview.Fate;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;

/** H2, H4 and H5: whatever happens between the look and the click, beside the click, or with a wrong clock. */
class ForgettingEdgesTest extends WithDatabase {

    @Autowired private Forgetting forgetting;
    @Autowired private Desk desk;
    @Autowired private TidyUp tidyUp;
    @Autowired @Qualifier("writer") private Tx writer;
    @Autowired @Qualifier("tidyUpLogin") private Tx tidyUpLogin;
    @Autowired @Qualifier("eraser") private Tx eraser;

    private final ReadingModel reads = new ReadingModel().changes(ACCESS, "the gate code: 2290")
            .changes(ADDRESS, "at 40 Long Acre").changes(CONTACT, "0555 0142").says(PITCH, "for the wedding only, 435",
                    "THIS_CUSTOMER", "SHORT_TIME", "EXTRA").changes(PITCH, "tune it to 440");
    private String hugh;

    @BeforeEach
    void hughHasACode() {
        hugh = customer("Hugh Tasker");
        tell(hugh, "2026-04-11",
                "The house is at 40 Long Acre. You'll need the gate code: 2290. Please tune it to 440.",
                reads);
        tell(hugh, "2026-04-20", "There was a fuss about parcels, so it's 6158 now.", reads);
    }

    // ── H4: the click confirms what was shown ────────────────────────

    @Test
    void aClickAfterAnyChangeIsRefused() {
        refusedAfter(() -> tell(hugh, "2026-05-01", "It smells a little musty inside.", reads));
        refusedAfter(() -> desk.point(hugh, new Pointer(ADDRESS, sentence(hugh, "6158").id(), null, "1")));
        refusedAfter(() -> desk.strike(fact(hugh, ADDRESS, "6158")));
        refusedAfter(() -> tell(hugh, "2026-05-02", "Could you make it, for the wedding only, 435?", reads));
        refusedAfter(() -> desk.dismiss(remark(hugh, PITCH, "wedding")));

        ForgetPreview parking = forgetting.preview(hugh, PARKING);
        assertThatThrownBy(() -> forgetting.confirm(hugh, ACCESS, parking.hash(), List.of()))
                .isInstanceOf(Refused.class);
        assertThatThrownBy(() -> forgetting.confirm(hugh, TIMES, parking.hash(), List.of()))
                .as("the same lists: nothing is on file for either").hasMessageContaining("have changed");
        String tom = customer("Tom Garrity");
        assertThatThrownBy(() -> forgetting.confirm(hugh, ACCESS, forgetting.preview(tom, ACCESS).hash(), List.of()))
                .isInstanceOf(Refused.class);
        assertThat(now(hugh, ACCESS, "2026-12-01")).as("nothing was deleted by any of them").contains("2290");
    }

    private void refusedAfter(Runnable change) {
        ForgetPreview seen = forgetting.preview(hugh, ACCESS);
        change.run();
        assertThatThrownBy(() -> forgetting.confirm(hugh, ACCESS, seen.hash(),
                seen.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT)))
                .isInstanceOf(Refused.class).hasMessageContaining("have changed since you looked");
    }

    @Test
    void whatTheSubjectRestsOnCannotStayAndWhatIsNotThereNeither() {
        ForgetPreview seen = forgetting.preview(hugh, ACCESS);
        assertThatThrownBy(() -> forgetting.confirm(hugh, ACCESS, seen.hash(), seen.ids(Fate.GOES)))
                .hasMessageContaining("can't stay");
        assertThatThrownBy(() -> forgetting.confirm(hugh, ACCESS, seen.hash(), List.of(999_999L)))
                .hasMessageContaining("the lists don't have");
        assertThat(seen.lines()).filteredOn(line -> line.sentence().text().contains("Long Acre")).singleElement()
                .satisfies(line -> assertThat(line.takesWithIt()).isEqualTo("a fact on ADDRESS"));
    }

    @Test
    void whatWasTakenBackOrSettledStillGoes() {
        tell(hugh, "2026-04-21", "There is a spare one in the shed.", new ReadingModel().says(ACCESS, "in the shed",
                "THIS_CUSTOMER", "NOW_ON", "EXTRA"));
        desk.dismiss(remark(hugh, ACCESS, "shed"));
        desk.strike(fact(hugh, ACCESS, "2290"));
        desk.point(hugh, new Pointer(ADDRESS, sentence(hugh, "6158").id(), null, "NEW"));
        desk.strike(fact(hugh, ADDRESS, "6158"));
        ForgetPreview seen = forgetting.preview(hugh, ACCESS);
        assertThat(seen.ids(Fate.GOES)).containsExactly(sentence(hugh, "2290").id(), sentence(hugh, "shed").id());
        assertThat(seen.ids(Fate.GOES_UNLESS_YOU_LET_IT_STAY)).as("a struck fact elsewhere protects nothing")
                .containsExactly(sentence(hugh, "6158").id());
        forgetting.confirm(hugh, ACCESS, seen.hash(), List.of());
        assertThat(log.all(hugh, LocalDate.parse("2026-12-31"))).isEmpty();
    }

    @Test
    void aRemarkThatAStrikeGaveBackIsNamedAgain() {
        tell(hugh, "2026-05-02", "Could you make it, for the wedding only, 435?", reads);
        desk.settle(remark(hugh, PITCH, "wedding"), fact(hugh, PITCH, "440"), null, null, null);
        desk.strike(fact(hugh, PITCH, "wedding"));
        assertThat(forgetting.preview(hugh, ACCESS).lines())
                .filteredOn(line -> line.sentence().text().contains("wedding")).singleElement()
                .satisfies(line -> assertThat(line.takesWithIt()).isEqualTo("an open remark on PITCH"));
    }

    /** Her house is still the second one, though nobody knows its address any more. */
    @Test
    void aKeyToldAfterTheAddressWasForgottenIsForTheHouseSheLivesIn() {
        ReadingModel later = new ReadingModel().changes(ADDRESS, "moved to 2 Sluice Lane").changes(ACCESS, "yard door");
        tell(hugh, "2026-05-01", "We have moved to 2 Sluice Lane.", later);
        ForgetPreview seen = forgetting.preview(hugh, ADDRESS);
        forgetting.confirm(hugh, ADDRESS, seen.hash(), seen.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT));
        clock.set("2026-12-02T10:00:00Z");
        tell(hugh, "2026-12-02T09:00:00Z", "Knock at the yard door.", later);
        assertThat(now(hugh, ACCESS, "2026-12-02")).contains("yard door");
    }

    // ── H5: clocks ───────────────────────────────────────────────────

    @Test
    void theSealIsANumberSoAWrongDateDoesNotPassIt() {
        superuser().sql("insert into message (customer_id, said_at, state) values (?, '2026-12-02', 'READ')")
                .param(hugh)
                .update();
        superuser().sql("""
                insert into sentence (message_id, customer_id, text)
                select max(message_id), ?, 'Remember that the gate code is 2290.' from message""").param(hugh).update();
        long ahead = superuser().sql("select max(sentence_id) from sentence").query(Long.class).single();
        forget(List.of(ahead));
        assertThatThrownBy(() -> desk.point(hugh, new Pointer(ACCESS, ahead, null, "1"))).as("dated tomorrow")
                .hasMessageContaining("said_after_the_forget");

        assertThatThrownBy(() -> eraser.inTransaction(hugh, db -> db.sql("""
                update subject set forgotten_through = 0 where customer_id = ? and name = 'ACCESS'""").param(hugh).update()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("the_seal_only_rises");
    }

    @Test
    void theSealCannotRiseOverASentenceThatStillSpeaks() {
        assertThatThrownBy(() -> eraser.inTransaction(hugh, db -> db.sql("""
                update subject set forgotten_through = 999999999 where customer_id = ? and name = 'ACCESS'""").param(hugh)
                .update())).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("said_after_the_forget");
    }

    @Test
    void aMessageFromBeforeTheClickOrAfterNowIsNotStored() {
        forget(List.of());
        for (String time : List.of("2026-12-01", "2026-12-01T09:59:59Z", "2026-12-01T10:00:00Z", "2026-02-01")) {
            assertThatThrownBy(() -> log.post(hugh, log.time(time), "The gate code is 2290.")).as(time)
                    .isInstanceOf(Refused.class).hasMessageContaining("before a subject was forgotten");
        }
        clock.set("2026-12-01T11:00:00Z");
        assertThatThrownBy(() -> log.post(hugh, log.time("2026-12-01T11:00:01Z"), "The gate code is 9034."))
                .hasMessageContaining("dated after now");
        assertThat(log.all(hugh, LocalDate.parse("2026-12-31"))).isEmpty();
        log.post(hugh, log.time(null), "The gate code is 9034.");
        assertThat(files.today(hugh).unread()).isEqualTo(1);
    }

    @Test
    void aSecondForgetWithAnEarlierClockLowersNothing() {
        forget(List.of(sentence(hugh, "Long Acre").id()));
        clock.set("2026-11-01T10:00:00Z");
        forget(List.of(sentence(hugh, "Long Acre").id()));
        assertThat(superuser().sql("select forgotten_at from subject where customer_id = ? and name = 'ACCESS'")
                .param(hugh)
                .query(OffsetDateTime.class).single().toInstant()).isEqualTo(at("2026-12-01T10:00:00Z"));
    }

    private void forget(List<Long> stays) {
        forgetting.confirm(hugh, ACCESS, forgetting.preview(hugh, ACCESS).hash(), stays);
    }

    // ── H2: two at once ──────────────────────────────────────────────

    /** Every way to write waits for the customer's lock, and the lock is let go in the order of asking. */
    @Test
    void nobodyWritesWhileSomebodyElseDoes() {
        ForgetPreview seen = forgetting.preview(hugh, ACCESS);
        List<CompletableFuture<?>> waiting = eachAtOnce(
                () -> forgetting.confirm(hugh, ACCESS, seen.hash(), List.of()),
                () -> log.post(hugh, at("2026-12-01T09:00:00Z"), "An old mail: the gate code is 2290."),
                () -> tidyUpLogin.inTransaction(hugh, db -> 0));
        assertThat(waiting.get(0)).isCompleted();
        assertThatThrownBy(() -> waiting.get(1).join()).isInstanceOf(CompletionException.class)
                .hasMessageContaining("before a subject was forgotten");
        assertThat(waiting.get(2)).isCompleted();
        assertThat(log.all(hugh, LocalDate.parse("2026-12-31"))).isEmpty();
    }

    @Test
    void theWriterFirstThenAClickWithAnOldList() {
        ForgetPreview seen = forgetting.preview(hugh, ACCESS);
        List<CompletableFuture<?>> waiting = eachAtOnce(
                () -> desk.point(hugh, new Pointer(ACCESS, sentence(hugh, "6158").id(), null, "1")),
                () -> forgetting.confirm(hugh, ACCESS, seen.hash(), List.of(sentence(hugh, "6158").id())));
        assertThat(waiting.get(0)).isCompleted();
        assertThatThrownBy(() -> waiting.get(1).join()).hasMessageContaining("have changed since you looked");
        assertThat(now(hugh, ACCESS, "2026-12-01")).contains("6158");
    }

    @Test
    void aMailThatArrivesJustBeforeTheClickIsNotLost() {
        ForgetPreview seen = forgetting.preview(hugh, ACCESS);
        List<CompletableFuture<?>> waiting = eachAtOnce(
                () -> log.post(hugh, at("2026-12-01T09:59:00Z"), "Please ring my daughter on 0555 0143 from now on."),
                () -> forgetting.confirm(hugh, ACCESS, seen.hash(), List.of()));
        assertThat(waiting.get(0)).isCompleted();
        assertThatThrownBy(() -> waiting.get(1).join()).hasMessageContaining("1 not read yet: read the messages first");
        assertThat(sentence(hugh, "0143")).isNotNull();
    }

    @Test
    void aClickWhileTheModelStillReadsIsRefused() {
        log.post(hugh, log.time("2026-06-01"), "I'm on 0555 0142 these days.");
        ForgetPreview seen = forgetting.preview(hugh, ACCESS);
        model.enqueue(request -> {
            assertThatThrownBy(() -> forgetting.confirm(hugh, ACCESS, seen.hash(), List.of()))
                    .hasMessage("1 not read yet: read the messages first");
            return reads.apply(request);
        });
        model.respondWith(reads);
        reader.readAll(runs.start(), hugh);
        assertThat(now(hugh, CONTACT, "2026-12-01")).contains("0142");
    }

    @Test
    void aTidyUpThatWasThinkingDuringTheClickAddsNothing() {
        long kept = sentence(hugh, "6158").id();
        ReadingModel finds = new ReadingModel().changes(ACCESS, "6158 now");
        model.respondWith(request -> {
            if (request.purpose().equals("judge")) {
                forget(List.of(kept));
            }
            return finds.apply(request);
        });
        assertThat(tidyUp.run(runs.start(), files.today(hugh)).pointed()).isEmpty();
        assertThat(files.today(hugh).remarks()).isEmpty();
        assertThatThrownBy(() -> tidyUpLogin.inTransaction(hugh, db -> db.sql("""
                insert into remark (customer_id, subject, forgotten_through, sentence_id)
                select customer_id, 'ACCESS', forgotten_through, ? from subject
                where customer_id = ? and name = 'ACCESS'""").params(kept, hugh).update()))
                .as("nor could any other code").hasMessageContaining("remark_said_after_the_forget");
    }

    /** Holds the customer's lock until everyone waits for it, in this order, and then lets go. */
    private List<CompletableFuture<?>> eachAtOnce(Callable<?>... work) {
        List<CompletableFuture<?>> all = new ArrayList<>();
        writer.inTransaction(hugh, db -> {
            for (var one : work) {
                all.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return one.call();
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }, Thread::startVirtualThread));
                awaitWaiting(all.size());
            }
            return 0;
        });
        all.forEach(one -> one.exceptionally(e -> null).orTimeout(20, TimeUnit.SECONDS).join());
        return all;
    }

    private static void awaitWaiting(int sessions) {
        for (int i = 0; i < 400; i++) {
            if (superuser().sql("select count(*) from pg_locks where locktype = 'advisory' and not granted")
                    .query(Integer.class).single() == sessions) {
                return;
            }
            LockSupport.parkNanos(10_000_000);
        }
        throw new AssertionError("nobody waits for the customer's lock");
    }
}
