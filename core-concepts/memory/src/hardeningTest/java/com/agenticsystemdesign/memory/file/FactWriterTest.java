package com.agenticsystemdesign.memory.file;

import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static com.agenticsystemdesign.memory.file.Subject.TIMES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.read.Finding;
import com.agenticsystemdesign.memory.read.Verdict;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A message is filed whole and in its turn, and a file is of one moment. */
class FactWriterTest extends WithDatabase {

    private static final Verdict NEWS =
            new Verdict(Verdict.About.THIS_CUSTOMER, Verdict.Time.NOW_ON, Verdict.File.DIFFERENT);

    @Autowired private FactWriter facts;

    @Test
    void aMessageIsFiledWholeOrStaysUnread() {
        String tom = customer("Tom Garrity");
        log.post(tom, log.time("2026-02-20"), "Any weekday after ten.");
        String vera = customer("Vera Hallam");
        log.post(vera, log.time("2026-02-20"), "Please tune it to 435 again.");
        Message message = log.nextUnread(vera).orElseThrow();
        Finding first = new Finding(PITCH, sentence(vera, "435"), false, null, NEWS);
        Finding second = new Finding(TIMES, sentence(tom, "weekday"), false, null, NEWS); // the database refuses it
        assertThatThrownBy(() -> facts.write(message, List.of(first, second)))
                .hasMessageContaining("fact_sentence_id_customer_id_fkey");
        assertThat(files.today(vera).facts()).isEmpty();
        assertThat(files.today(vera).unread()).as("its news isn't lost: the next reader gets it").isEqualTo(1);
    }

    @Test
    void whatWasWrittenFirstIsReadFirst() {
        String vera = customer("Vera Hallam");
        log.post(vera, log.time("2026-11-03"), "Please make it 440 from now on.");
        log.post(vera, log.time("2026-02-20"), "Please tune it to 435 again.");
        model.respondWith(new ReadingModel().changes(PITCH, "to 435").changes(PITCH, "make it 440"));
        reader.readAll(runs.start(), vera);
        assertThat(now(vera, PITCH, "2026-12-01")).contains("440");
        assertThat(files.today(vera).remarks()).as("read the other way round, the older one would be late").isEmpty();
    }

    @Test
    void theNewestRemarkIsTheOneWrittenLast() {
        String vera = customer("Vera Hallam");
        ReadingModel reads = new ReadingModel().says(TIMES, "Fridays", "THIS_CUSTOMER", "SHORT_TIME", "EXTRA")
                .says(TIMES, "Mondays", "THIS_CUSTOMER", "SHORT_TIME", "EXTRA").changes(TIMES, "Mornings");
        tell(vera, "2026-02-03", "Mornings suit me best of all.", reads);
        tell(vera, "2026-09-03", "Fridays are fine this month.", reads);
        tell(vera, "2026-06-03", "Mondays are fine this month.", reads);
        assertThat(files.today(vera).print(false)).contains("also said on 3 September 2026, not settled (and 1 more)");
    }

    /** Somebody settles a remark between the query for the facts and the one for the remarks. */
    @Test
    void aFileIsOfOneMoment() throws Exception {
        String vera = customer("Vera Hallam");
        ReadingModel reads = new ReadingModel().changes(TIMES, "Mornings")
                .says(TIMES, "Fridays", "THIS_CUSTOMER", "NOW_ON", "EXTRA");
        tell(vera, "2026-02-03", "Mornings suit me best of all.", reads);
        tell(vera, "2026-06-03", "Fridays might also be possible.", reads);
        CustomerFile before = files.today(vera);
        long fridays = sentence(vera, "Fridays").id();
        CompletableFuture<CustomerFile> file;
        superuser().sql("begin").update();
        try {
            superuser().sql("lock table remark").update();
            file = CompletableFuture.supplyAsync(() -> files.today(vera), Thread::startVirtualThread);
            awaitWaiting();
            superuser().sql("""
                    insert into fact (customer_id, subject, forgotten_through, sentence_id, starts_on)
                    values (?, 'TIMES', 0, ?, '2026-06-03')""").params(vera, fridays).update();
            superuser().sql("update remark set settled_at = now() where sentence_id = ?").param(fridays).update();
        } finally {
            superuser().sql("commit").update();
        }
        assertThat(file.get(20, TimeUnit.SECONDS)).as("neither the fact nor the remark would be the worst")
                .isEqualTo(before);
        assertThat(files.today(vera).facts()).hasSize(2);
    }

    private static void awaitWaiting() {
        for (int i = 0; i < 400; i++) {
            if (superuser().sql("select count(*) from pg_locks where relation = 'remark'::regclass and not granted")
                    .query(Integer.class).single() == 1) {
                return;
            }
            LockSupport.parkNanos(10_000_000);
        }
        throw new AssertionError("nobody waits for the remarks");
    }
}
