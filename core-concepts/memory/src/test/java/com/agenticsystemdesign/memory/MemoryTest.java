package com.agenticsystemdesign.memory;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.CONTACT;
import static com.agenticsystemdesign.memory.file.Subject.PARKING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.answer.Answer;
import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FactWriter;
import com.agenticsystemdesign.memory.forget.ForgetPreview;
import com.agenticsystemdesign.memory.forget.ForgetPreview.Fate;
import com.agenticsystemdesign.memory.forget.Forgetting;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import com.agenticsystemdesign.memory.tidy.DeskList;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/**
 * The lesson, step by step, from plain notes to a file that can forget. The model is scripted with what it says. Two
 * steps need no database and stand beside their classes: C4, what a sentence may change, in {@code read.EffectTest},
 * and C6, a file of fixed size, in {@code answer.FixedSizeTest}.
 */
class MemoryTest extends WithDatabase {

    @Autowired private Desk desk;
    @Autowired private DeskList deskList;
    @Autowired private TidyUp tidyUp;
    @Autowired private Forgetting forgetting;
    @Autowired private AnswerStep answers;
    @Autowired private PlainNotes plainNotes;
    @Autowired @Qualifier("writer") private Tx writer;
    @Autowired @Qualifier("tidyUpLogin") private Tx tidyUpLogin;

    /** C1, without the fix. Pins the failure: two keys side by side, and nothing says which one is out of date. */
    @Test
    void plainNotesHandOverTheOldKeyBesideTheNewOne() {
        String vera = customer("Vera Hallam");
        log.post(vera, log.time("2026-06-14"), "Ada at number 9 keeps our key now, ring her bell twice.");
        log.post(vera, log.time("2026-10-12"), "The street door here has a code, 4417, just walk up.");
        model.enqueueReply("{\"notes\": [\"Ada at number 9 keeps the key, ring twice\"]}")
                .enqueueReply("{\"notes\": [\"Street door code: 4417\"]}").enqueueReply("Ring Ada's bell twice.");
        plainNotes.remember(runs.start(), vera, log.all(vera, LocalDate.parse("2026-12-01")));

        assertThat(plainNotes.ask(runs.start(), vera, "Vera Hallam", "How do I get in?"))
                .isEqualTo("Ring Ada's bell twice.");
        assertThat(model.received().getLast().messages().getLast().content()).isEqualTo("""
                What you remember about Vera Hallam:
                - Ada at number 9 keeps the key, ring twice
                - Street door code: 4417

                Question: How do I get in?""");
    }

    /** C2: write down when a thing began; its end follows from the next one. */
    @Test
    void aFactEndsWhereTheNextOneBegins() {
        String vera = customer("Vera Hallam");
        ReadingModel reads = new ReadingModel().changes(ACCESS, "the key is under the blue flowerpot")
                .changes(ACCESS, "Ada at number 9 keeps our key now")
                .changes(ADDRESS, "a sentence that isn't in the message at all, the model made it up");
        tell(vera, "2026-02-03", "Could you tune my upright? If nobody answers, the key is under the blue flowerpot.",
                reads);
        tell(vera, "2026-06-14", "All our locks are new. Ada at number 9 keeps our key now, ring her bell twice.",
                reads);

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
        ReadingModel reads = new ReadingModel()
                .changes(ADDRESS, "14 Cooper's Row").changes(ACCESS, "under the flowerpot")
                .announces(ADDRESS, "the piano is at 3 Tanyard Lane")
                .changes(ACCESS, "Ada at number 9 has our key now")
                .changes(ACCESS, "the street door has a code, 4417");
        tell(vera, "2026-02-03", "We're at 14 Cooper's Row. The key is under the flowerpot.", reads);
        tell(vera, "2026-08-30", "From 1 October the piano is at 3 Tanyard Lane. Ada at number 9 has our key now.",
                reads);
        tell(vera, "2026-09-05", "Over there the street door has a code, 4417.", reads);

        CustomerFile september = file(vera, "2026-09-10");
        assertThat(september.known(ACCESS).orElseThrow().sentence().text()).contains("flowerpot");
        assertThat(september.print(false)).contains("from 1 October 2026 on: ").doesNotContain("Ada", "4417");
        assertThat(september.notes()).containsExactly("Waiting at the desk: ACCESS 2");
        assertThat(now(vera, ACCESS, "2026-10-01")).as("the key of the old house, whatever comes next").isNull();

        // Judith asks Vera. She files the new door first and Ada after it, and still each key has its own house.
        clock.set("2026-09-10T09:00:00Z");
        LocalDate saidOn = LocalDate.parse("2026-09-05"); // the code works already, but it's no use before the move
        desk.settle(remark(vera, ACCESS, "4417"), fact(vera, ACCESS, "flowerpot"), null, saidOn, "2");
        desk.settle(remark(vera, ACCESS, "Ada"), fact(vera, ACCESS, "flowerpot"), null, null, "1");
        assertThat(now(vera, ACCESS, "2026-09-30")).contains("Ada");
        assertThat(now(vera, ACCESS, "2026-10-01")).contains("4417");
        assertThat(file(vera, "2026-10-01").print(true)).contains("now, since 1 October 2026, at place 2: ",
                "no longer, held from 30 August 2026 until 1 October 2026, at place 1: ");

        desk.strike(fact(vera, ADDRESS, "Tanyard"));
        assertThat(now(vera, ACCESS, "2026-10-01")).as("the move is off: the code never opens anything")
                .contains("Ada");
        assertThat(now(vera, ADDRESS, "2026-10-01")).contains("Cooper's Row");
    }

    /** C5: the model can end a fact by mistake. A person is shown every ending, and one click takes it back whole. */
    @Test
    void aWrongEndingIsShownToAPersonAndTakenBackWhole() {
        String mina = customer("Mina Osei");
        ReadingModel reads = new ReadingModel()
                .changes(ADDRESS, "17 Chapel Row").changes(ACCESS, "the bell does the job")
                .changes(PARKING, "Park in our drive").changes(ADDRESS, "a small Marlin grand in its place");
        tell(mina, "2026-02-06", "We're at 17 Chapel Row. Park in our drive, there's room for a van. "
                + "For now the bell does the job.", reads);
        CustomerFile before = file(mina, "2026-12-01");
        tell(mina, "2026-11-17", "The old Finch went to the school and we have a small Marlin grand in its place.",
                reads);
        assertThat(now(mina, ACCESS, "2026-12-01")).as("a new piano, taken for a new address").isNull();
        assertThat(now(mina, PARKING, "2026-12-01")).isNull();

        DeskList.Waiting waiting = waiting(mina);
        assertThat(waiting.endings()).singleElement().satisfies(ending -> {
            assertThat(ending.fact().sentence().text()).contains("Marlin");
            assertThat(ending.ended()).extracting(Fact::subject).containsExactly(ADDRESS, ACCESS, PARKING);
        });
        desk.strike(waiting.endings().getFirst().fact().id());
        assertThat(file(mina, "2026-12-01").facts()).isEqualTo(before.facts());
        assertThat(deskList.waiting()).noneMatch(one -> one.customer().equals(mina));
    }

    /** C5, the other way back: a corrected house number is no new house. */
    @Test
    void theSamePlaceUnderACorrectedNumberKeepsItsKey() {
        String edda = customer("Edda Quill");
        ReadingModel reads = new ReadingModel()
                .changes(ADDRESS, "31 Quay Street").changes(ACCESS, "Knock at the yard door")
                .changes(PARKING, "Park on the quay").changes(PARKING, "by the crane")
                .changes(ADDRESS, "it's 13 and not 31").changes(ADDRESS, "We've moved to 2 Sluice Lane");
        tell(edda, "2026-02-03", "We're at 31 Quay Street. Knock at the yard door, please. Park on the quay itself.",
                reads);
        tell(edda, "2026-02-10", "I gave you the wrong number, it's 13 and not 31.", reads);
        assertThat(now(edda, ACCESS, "2026-02-11")).isNull();
        tell(edda, "2026-02-11", "Better leave the van by the crane from now on.", reads);

        desk.samePlace(fact(edda, ADDRESS, "13 and not 31"));
        assertThat(now(edda, ACCESS, "2026-02-11")).contains("yard door");
        assertThat(now(edda, PARKING, "2026-02-10")).contains("quay itself");
        assertThat(now(edda, PARKING, "2026-02-11")).as("filed under the new number, and it comes along").contains("crane");
        assertThat(now(edda, ADDRESS, "2026-02-11")).contains("13 and not 31");

        tell(edda, "2026-03-01", "We've moved to 2 Sluice Lane.", reads);
        assertThat(now(edda, ACCESS, "2026-03-02")).as("the next real move ends them").isNull();
        assertThat(now(edda, PARKING, "2026-03-02")).isNull();

        // An address that was a misreading from the start: struck, the key that was told with it stays.
        String tom = customer("Tom Garrity");
        ReadingModel misread = new ReadingModel()
                .changes(ADDRESS, "8 Weir Street").changes(ACCESS, "just ring the bell")
                .changes(ADDRESS, "22 Mill Rise");
        tell(tom, "2026-02-03", "A neighbour at 8 Weir Street gave me your card. You can just ring the bell.", misread);
        desk.strike(fact(tom, ADDRESS, "Weir Street"));
        tell(tom, "2026-02-20", "My baby grand is at 22 Mill Rise.", misread);
        assertThat(now(tom, ACCESS, "2026-02-21")).contains("ring the bell");
    }

    /** C7: what runs while nobody looks may point at a sentence. A person decides. */
    @Test
    void theTidyUpCanPointButNotWrite() {
        String hugh = customer("Hugh Tasker");
        ReadingModel first = new ReadingModel().changes(ADDRESS, "40 Long Acre").changes(ACCESS, "gate code: 2290");
        tell(hugh, "2026-04-11", "The house is 40 Long Acre. You'll need the gate code: 2290.", first);
        tell(hugh, "2026-07-16", "There was a fuss about parcels, so the gate is on 6158 these days.", first);
        assertThat(file(hugh, "2026-12-01").remarks()).as("missed, and nothing says so").isEmpty();

        model.respondWith(new ReadingModel().changes(ADDRESS, "the gate is on 6158"));
        assertThat(tidyUp.run(runs.start(), files.today(hugh)).pointed()).singleElement().satisfies(pointed ->
                assertThat(pointed.sentence().text()).contains("6158"));
        assertThat(now(hugh, ADDRESS, "2026-12-01")).as("the file is as it was").contains("Long Acre");
        assertThat(files.today(hugh).print(false)).doesNotContain("6158");
        assertThatThrownBy(() -> tidyUpLogin.inTransaction(hugh, db -> FactWriter.addFact(db, hugh, ACCESS,
                sentence(hugh, "6158").id(), LocalDate.parse("2026-07-16"), 1))).rootCause()
                        .hasMessageContaining("permission denied for table fact");

        model.reset();
        model.enqueueReply(reply("The gate code is 2290.", sentence(hugh, "2290").id()));
        Answer answer = answers.answer(runs.start(), files.today(hugh), "What is the gate code?");
        assertThat(answer.notes()).containsExactly("Waiting at the desk: ADDRESS 1");
        assertThat(prompt()).contains("What is the gate code?").doesNotContain("Waiting");

        // Judith settles it too fast, as a new address. One click takes that back, and the sentence waits again.
        desk.settle(remark(hugh, ADDRESS, "6158"), fact(hugh, ADDRESS, "Long Acre"), null, null, "NEW");
        desk.strike(fact(hugh, ADDRESS, "6158"));
        desk.settle(remark(hugh, ADDRESS, "6158"), fact(hugh, ACCESS, "2290"), ACCESS, null, "1");
        assertThat(now(hugh, ACCESS, "2026-12-01")).contains("6158");
        assertThat(files.today(hugh).noLonger(ACCESS).orElseThrow().ends()).isEqualTo("2026-07-16");
        assertThat(files.today(hugh).notes()).isEmpty();
    }

    /** C8, before the click: three lists to read, and nothing is deleted that nobody has filed. */
    @Test
    void aPersonSeesWhatGoesBeforeASubjectIsForgotten() {
        String hugh = hughWithThreeWaysIn();
        log.post(hugh, log.time("2026-11-30"), "Is it true that you mend harmoniums too?");
        ForgetPreview tooEarly = forgetting.preview(hugh, ACCESS);
        assertThatThrownBy(() -> forgetting.confirm(hugh, ACCESS, tooEarly.hash(), List.of()))
                .isInstanceOf(Refused.class).hasMessage("1 not read yet: read the messages first");
        model.respondWith(new ReadingModel());
        reader.readAll(runs.start(), hugh);

        ForgetPreview preview = forgetting.preview(hugh, ACCESS);
        assertThat(preview.ids(Fate.GOES)).containsExactly(sentence(hugh, "shed").id(), sentence(hugh, "2290").id());
        assertThat(preview.ids(Fate.GOES_UNLESS_YOU_LET_IT_STAY)).as("a remark elsewhere doesn't protect a code")
                .containsExactly(sentence(hugh, "6158").id(), sentence(hugh, "harmoniums").id());
        assertThat(preview.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT))
                .containsExactly(sentence(hugh, "Long Acre").id(), sentence(hugh, "open up").id());
    }

    /** C8, after it: whichever code, model or person tries, nothing from before speaks about the subject again. */
    @Test
    void aForgottenSubjectHasNoWayBack() {
        String hugh = hughWithThreeWaysIn();
        ForgetPreview preview = forgetting.preview(hugh, ACCESS);
        long opensUp = sentence(hugh, "open up").id();
        forgetting.confirm(hugh, ACCESS, preview.hash(), List.of(sentence(hugh, "Long Acre").id(), opensUp));
        assertThat(sentences(hugh)).hasSize(2).noneMatch(text -> text.contains("2290") || text.contains("6158"));

        // "... and I'll come home to open up" stayed, and tells how to get in. Nobody can make it say so again:
        model.respondWith(new ReadingModel().changes(ACCESS, "come home to open up"));
        tidyUp.run(runs.start(), files.today(hugh));
        assertThatThrownBy(() -> desk.point(hugh, new Pointer(ACCESS, opensUp, null, "1")))
                .hasMessageContaining("said_after_the_forget");
        assertThatThrownBy(() -> insertWithSeal(hugh, opensUp, 0)).as("a writer that has read the old seal")
                .hasMessageContaining("fact_customer_id_subject_forgotten_through_fkey");
        for (String day : List.of("2026-02-01", "2026-05-01", "2026-12-01")) {
            assertThat(now(hugh, ACCESS, day)).as("nor is the shed back, which 2290 had ended").isNull();
        }

        assertThatThrownBy(() -> log.post(hugh, at("2026-12-01T08:00:00Z"), "The gate code is 2290, as always."))
                .as("written two hours before the click, fetched after it").isInstanceOf(Refused.class);
        clock.set("2026-12-01T15:30:00Z");
        tell(hugh, "2026-12-01T15:00:00Z", "The new code is 9034, by the way.",
                new ReadingModel().changes(ACCESS, "The new code is 9034"));
        assertThat(now(hugh, ACCESS, "2026-12-01")).as("written after it").contains("9034");
    }

    /** The shed, then 2290, and 6158, which the tidy-up has taken for an address. */
    private String hughWithThreeWaysIn() {
        String hugh = customer("Hugh Tasker");
        ReadingModel reads = new ReadingModel()
                .changes(ADDRESS, "40 Long Acre").changes(ACCESS, "key is in the shed")
                .changes(ACCESS, "gate code: 2290").changes(CONTACT, "Ring me on 0555 0142");
        tell(hugh, "2026-01-14", "The house is 40 Long Acre. The key is in the shed.", reads);
        tell(hugh, "2026-04-11",
                "You'll need the gate code: 2290. Ring me on 0555 0142 and I'll come home to open up.", reads);
        tell(hugh, "2026-07-16", "There was a fuss about parcels, so the gate is on 6158 these days.", reads);
        model.respondWith(new ReadingModel().changes(ADDRESS, "the gate is on 6158"));
        tidyUp.run(runs.start(), files.today(hugh));
        return hugh;
    }

    /** C8, the last part: a forgotten date still ends what came before, and stands in nobody's way. */
    @Test
    void aForgottenMoveDoesNotKeepTheNextAddressWaiting() {
        String vera = customer("Vera Hallam");
        ReadingModel reads = new ReadingModel()
                .changes(ADDRESS, "14 Cooper's Row").changes(ACCESS, "under the flowerpot")
                .announces(ADDRESS, "3 Tanyard Lane").changes(ADDRESS, "5 Orchard Close");
        clock.set("2026-09-01T10:00:00Z");
        tell(vera, "2026-02-03", "We're at 14 Cooper's Row. The key is under the flowerpot.", reads);
        tell(vera, "2026-08-30", "From 1 October the piano is at 3 Tanyard Lane.", reads);
        ForgetPreview preview = forgetting.preview(vera, ADDRESS);
        forgetting.confirm(vera, ADDRESS, preview.hash(), preview.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT));
        assertThat(now(vera, ADDRESS, "2026-09-01")).isNull();
        assertThat(now(vera, ACCESS, "2026-09-01")).contains("flowerpot");

        clock.set("2026-09-10T10:00:00Z");
        tell(vera, "2026-09-10", "The piano is at 5 Orchard Close now.", reads);
        assertThat(now(vera, ADDRESS, "2026-09-10")).contains("Orchard Close");
        assertThat(now(vera, ACCESS, "2026-09-10")).as("the key of a house whose address nobody knows any more")
                .isNull();
    }

    /** C9: the tuner sees an answer only with the customer's own sentence under it. */
    @Test
    void anAnswerNamesTheSentenceItRestsOn() {
        String vera = customer("Vera Hallam");
        ReadingModel reads = new ReadingModel()
                .changes(ACCESS, "under the blue flowerpot").changes(ACCESS, "Ada at number 9")
                .changes(ACCESS, "has a code, 4417");
        tell(vera, "2026-02-03", "The key is under the blue flowerpot by the back door.", reads);
        tell(vera, "2026-05-18", "My sister keeps her spare key under a stone, can you imagine.", reads);
        tell(vera, "2026-06-14", "Ada at number 9 keeps our key now.", reads);
        tell(vera, "2026-10-12", "The street door here has a code, 4417, just walk up.", reads);
        Sentence code = sentence(vera, "4417");
        model.reset();

        model.enqueueReply(reply("Use code 4417.", 999_999, code.id()));
        Answer answer = answers.answer(runs.start(), files.today(vera), "Is the key under the flowerpot?");
        assertThat(answer.text()).isEqualTo("Use code 4417.");
        assertThat(answer.sentences()).containsExactly(code);
        assertThat(answer.sentences().getFirst().on()).isEqualTo("2026-10-12");
        assertThat(prompt()).contains("Lines outside the file").contains("under a stone")
                .as("ended, and without its dates it would look as good as new")
                .doesNotContain("flowerpot by the back door");

        model.enqueueReply(reply("The key is with the baker.", 999_999));
        Answer made = answers.answer(runs.start(), files.today(vera), "Who has the key?");
        assertThat(made.known()).isFalse();
        assertThat(made.text()).isEqualTo("The file doesn't say.");
        model.enqueueReply("{\"lines\": [" + code.id() + "], \"known\": false, \"answer\": \"Perhaps the baker?\"}");
        assertThat(answers.answer(runs.start(), files.today(vera), "Who has the key?").text())
                .isEqualTo("The file doesn't say.");
        model.enqueueReply("{\"lines\": [" + code.id());
        assertThatThrownBy(() -> answers.answer(runs.start(), files.today(vera), "Who has the key?"))
                .as("half a reply isn't \"the file doesn't say\"").hasMessageContaining("can't be read");
    }

    private static String reply(String answer, long... lines) {
        return "{\"lines\": " + Arrays.toString(lines) + ", \"known\": true, \"answer\": \"" + answer + "\"}";
    }

    private String prompt() {
        return model.received().getLast().messages().getLast().content();
    }

    private DeskList.Waiting waiting(String customer) {
        return deskList.waiting().stream().filter(one -> one.customer().equals(customer)).findFirst().orElseThrow();
    }

    private List<String> sentences(String customer) {
        return log.all(customer, LocalDate.parse("2026-12-31")).stream().flatMap(message -> message.sentences()
                .stream())
                .map(Sentence::text).toList();
    }

    private void insertWithSeal(String customer, long sentence, long seal) {
        writer.inTransaction(customer, db -> db.sql("""
                insert into fact (customer_id, subject, forgotten_through, sentence_id, starts_on, place)
                values (?, 'ACCESS', ?, ?, '2026-04-11', 1)""").params(customer, seal, sentence).update());
    }

    private static List<String> columnsOf(String table) {
        return superuser().sql("select column_name from information_schema.columns where table_name = ?").param(table)
                .query(String.class).list();
    }
}
