package com.agenticsystemdesign.memory;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The lesson, step by step, from plain notes to a file that can forget. The model is scripted with what it says. */
class MemoryTest extends WithDatabase {

    @Autowired private Desk desk;

    /** C2: write down when a thing began; its end follows from the next one. */
    @Test
    void aFactEndsWhereTheNextOneBegins() {
        String vera = customer("Vera Hallam");
        ReadingModel reads = new ReadingModel().changes(ACCESS, "the key is under the blue flowerpot")
                .changes(ACCESS, "Ada at number 9 keeps our key now")
                .changes(ADDRESS, "a sentence that isn't in the message at all, the model made it up");
        tell(vera, "2026-02-03", "Could you tune my upright? If nobody answers, the key is under the blue flowerpot.", reads);
        tell(vera, "2026-06-14", "All our locks are new. Ada at number 9 keeps our key now, ring her bell twice.", reads);

        assertThat(now(vera, ACCESS, "2026-06-13")).contains("flowerpot");
        assertThat(now(vera, ACCESS, "2026-06-14")).contains("Ada");
        assertThat(file(vera, "2026-12-01").facts()).satisfiesExactly(
                flowerpot -> {
                    assertThat(flowerpot.ends()).isEqualTo("2026-06-14");
                    assertThat(flowerpot.endedBy()).isEqualTo(fact(vera, ACCESS, "Ada"));
                },
                ada -> assertThat(ada.ends()).isNull());
        assertThat(columnsOf("fact")).as("nobody can forget to write an end: there is nowhere to write it")
                .contains("starts_on").noneMatch(column -> column.contains("end") || column.contains("until"));
        assertThat(file(vera, "2026-12-01").print(false)).contains("""
                ACCESS, how to get in:
                  now, since 14 June 2026: [%d] "Ada at number 9 keeps our key now, ring her bell twice."
                  no longer, held from 3 February 2026 until 14 June 2026: [%d] "If nobody answers, the key is under the \
                blue flowerpot."
                """.formatted(sentence(vera, "Ada").id(), sentence(vera, "flowerpot").id()));

        // A third key in November, told late: there is still one key for every day.
        tell(vera, "2026-11-20", "From 5 November the key is with the baker downstairs.",
                new ReadingModel().announces(ACCESS, "the key is with the baker"));
        assertThat(now(vera, ACCESS, "2026-11-04")).contains("Ada");
        assertThat(now(vera, ACCESS, "2026-11-05")).contains("baker");
        assertThat(now(vera, ACCESS, "2026-03-01")).contains("flowerpot");
    }

    /** C3: a key opens one house. While a move is announced, only a person can say which. */
    @Test
    void aKeyIsCurrentOnlyAtTheHouseItOpens() {
        String vera = customer("Vera Hallam");
        ReadingModel reads = new ReadingModel().changes(ADDRESS, "14 Cooper's Row").changes(ACCESS, "under the flowerpot")
                .announces(ADDRESS, "the piano is at 3 Tanyard Lane").changes(ACCESS, "Ada at number 9 has our key now")
                .changes(ACCESS, "the street door has a code, 4417");
        tell(vera, "2026-02-03", "We're at 14 Cooper's Row. The key is under the flowerpot.", reads);
        tell(vera, "2026-08-30", "From 1 October the piano is at 3 Tanyard Lane. Ada at number 9 has our key now.", reads);
        tell(vera, "2026-09-05", "Over there the street door has a code, 4417.", reads);

        CustomerFile september = file(vera, "2026-09-10");
        assertThat(september.known(ACCESS).orElseThrow().sentence().text()).contains("flowerpot");
        assertThat(september.print(false)).contains("from 1 October 2026 on: ").doesNotContain("Ada", "4417");
        assertThat(september.notes()).containsExactly("Waiting at the desk: ACCESS 2");
        assertThat(now(vera, ACCESS, "2026-10-01")).as("the key of the old house, whatever comes next").isNull();

        // Judith asks Vera. The new door first, then Ada: the order doesn't matter, each key waits for its own house.
        clock.set("2026-09-10T09:00:00Z");
        desk.settle(remark(vera, ACCESS, "4417"), fact(vera, ACCESS, "flowerpot"), null, null, "2");
        desk.settle(remark(vera, ACCESS, "Ada"), fact(vera, ACCESS, "flowerpot"), null, null, "1");
        assertThat(now(vera, ACCESS, "2026-09-30")).contains("Ada");
        assertThat(now(vera, ACCESS, "2026-10-01")).contains("4417");
        assertThat(file(vera, "2026-10-01").print(true)).contains("now, since 1 October 2026, at place 2: ",
                "no longer, held from 30 August 2026 until 1 October 2026, at place 1: ");

        desk.strike(fact(vera, ADDRESS, "Tanyard"));
        assertThat(now(vera, ACCESS, "2026-10-01")).as("the move is off: the code never opens anything").contains("Ada");
        assertThat(now(vera, ADDRESS, "2026-10-01")).contains("Cooper's Row");
    }

    private static List<String> columnsOf(String table) {
        return superuser().sql("select column_name from information_schema.columns where table_name = ?").param(table)
                .query(String.class).list();
    }
}
