package com.agenticsystemdesign.memory.tidy;

import static com.agenticsystemdesign.memory.file.Subject.CONTACT;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.read.CopyStep.Copied;
import com.agenticsystemdesign.memory.run.Run;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What the pass brings to the desk, and what it leaves where it is. */
class TidyUpTest extends WithDatabase {

    @Autowired private TidyUp tidyUp;
    @Autowired private Desk desk;

    private String rosa;

    @BeforeEach
    void rosasPitchIsOnFile() {
        rosa = customer("Rosa Pym");
        ReadingModel first = new ReadingModel().changes(PITCH, "tune it to 440");
        tell(rosa, "2026-02-02", "It was once at 435, I believe.", first);
        tell(rosa, "2026-03-02", "Please tune it to 440.", first);
        tell(rosa, "2026-09-03", "My cousin has her grand at 442.", first);
    }

    @Test
    void whatIsOlderThanTheFactOrTheSameStaysWhereItIs() {
        assertThat(looked(new ReadingModel().changes(PITCH, "It was once at 435"))).isEmpty();
        assertThat(looked(new ReadingModel().says(PITCH, "her grand at 442", "THIS_CUSTOMER", "NOW_ON", "SAME")))
                .isEmpty();
        assertThat(files.today(rosa).remarks()).isEmpty();
    }

    @Test
    void somebodyElsesNumberIsWorthALookAndTheirNewsIsNot() {
        tell(rosa, "2026-10-01", "Her husband sings in the choir.", new ReadingModel());
        assertThat(looked(new ReadingModel().says(PITCH, "her grand at 442", "OTHER", "NOW_ON", "DIFFERENT")
                .says(CONTACT, "Her husband sings", "OTHER", "NOW_ON", "DIFFERENT"))).singleElement()
                .satisfies(copied ->
                        assertThat(copied.sentence().text()).contains("442"));
        assertThat(files.today(rosa).remarks()).singleElement().satisfies(remark ->
                assertThat(remark.inFile()).as("the answer step never sees it").isFalse());
        assertThat(looked(new ReadingModel().changes(PITCH, "her grand at 442"))).as("something points at it now")
                .isEmpty();
    }

    @Test
    void oneReplyThatCannotBeReadDoesNotEndThePass() {
        tell(rosa, "2026-10-01", "The choir sings at 443.", new ReadingModel());
        ReadingModel finds = new ReadingModel().changes(PITCH, "sings at 443").changes(PITCH, "her grand at 442");
        model.enqueueReply("?").enqueueReply("?"); // the newest comes first
        assertThat(looked(finds)).singleElement().satisfies(copied ->
                assertThat(copied.sentence().text()).contains("442"));
        assertThat(looked(finds)).as("it stays loose for the next pass").singleElement().satisfies(copied ->
                assertThat(copied.sentence().text()).contains("443"));
    }

    /** A remark on the first subject would hide the sentence from every later pass, and the second with it. */
    @Test
    void aPassThatStopsBetweenTwoSubjectsOfASentenceLeavesItToTheNext() {
        ReadingModel both = new ReadingModel().changes(CONTACT, "her grand at 442").changes(PITCH, "her grand at 442");
        model.respondWith(both);
        assertThat(tidyUp.run(new Run("short", 1.00, 2), files.today(rosa))).as("one copy and one verdict")
                .isEqualTo(new TidyUp.Report(0, List.of()));
        assertThat(looked(both)).extracting(Copied::subject).containsExactly(CONTACT, PITCH);
    }

    @Test
    void aPassThatReachesItsLimitKeepsWhatItFound() {
        model.respondWith(new ReadingModel().changes(PITCH, "her grand at 442"));
        TidyUp.Report report = tidyUp.run(new Run("short", 1.00, 3), files.today(rosa));
        assertThat(report.pointed()).hasSize(1);
        assertThat(report.looked()).isEqualTo(1);
        assertThat(files.today(rosa).remarks()).hasSize(1);
    }

    /** A remark on a message that nobody has read would be in the reader's way, and it would never be read. */
    @Test
    void whatNobodyHasReadIsLeftToTheReader() {
        ReadingModel finds = new ReadingModel().changes(PITCH, "make it 443");
        log.post(rosa, log.time("2026-10-01"), "Could you make it 443 from now on?");
        assertThat(looked(finds)).isEmpty();
        reader.readAll(runs.start(), rosa);
        assertThat(now(rosa, PITCH, "2026-12-01")).contains("443");
    }

    @Test
    void aNoIsANoForEveryNightToCome() {
        ReadingModel finds = new ReadingModel().changes(PITCH, "her grand at 442");
        assertThat(looked(finds)).hasSize(1);
        desk.dismiss(remark(rosa, PITCH, "442"));
        assertThat(tidyUp.run(runs.start(), files.today(rosa))).as("only the sentence about 435 is still loose")
                .isEqualTo(new TidyUp.Report(1, List.of()));
        assertThat(files.today(rosa).remarks()).isEmpty();
    }

    /** What its login may not do is in RightsTest. This is that the pass has no other: the writer's right is taken away. */
    @Test
    void thePassUsesItsOwnLogin() {
        superuser().sql("revoke insert on remark from writer").update();
        try {
            assertThat(looked(new ReadingModel().changes(PITCH, "her grand at 442"))).hasSize(1);
        } finally {
            superuser().sql("grant insert on remark to writer").update();
        }
    }

    private List<Copied> looked(ReadingModel reads) {
        model.respondWith(reads);
        return tidyUp.run(runs.start(), files.today(rosa)).pointed();
    }
}
