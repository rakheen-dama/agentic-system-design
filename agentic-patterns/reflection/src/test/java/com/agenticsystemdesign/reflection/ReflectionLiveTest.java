package com.agenticsystemdesign.reflection;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.reflection.brief.Briefs;
import com.agenticsystemdesign.reflection.loop.ReflectionLoop;
import com.agenticsystemdesign.reflection.loop.RunReport;
import com.agenticsystemdesign.reflection.loop.RunReport.VersionReport;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.run.Runs;
import com.agenticsystemdesign.reflection.version.StopReason;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** One whole run on a real model. It asserts the guarantees, which hold whatever the model writes, and no quality. */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class ReflectionLiveTest {

    @Test
    void aNoticeWrittenFromScratchEndsNoWorseThanItsFirstDraft(@Autowired ReflectionLoop loop, @Autowired Runs runs,
                                                               @Autowired Briefs briefs) {
        Run run = runs.start();
        RunReport report = loop.run(run, briefs.find("skerra-gearbox").orElseThrow(), null);

        for (VersionReport v : report.versions()) {
            System.out.printf("v%d %s findings=%s unproven=%s%n   %s%n   %s%n", v.number(), v.failures(),
                    v.findings(), v.unproven(), v.text(), v.standing());
        }
        System.out.printf("kept v%d, %s, open %s, %d calls, $%.6f%n", report.returned(), report.stopReason(),
                report.open(), report.calls(), report.costUsd());

        assertThat(report.versions().getFirst().failures())
                .containsAll(report.versions().get(report.returned() - 1).failures());
        assertThat(report.calls()).isLessThanOrEqualTo(12);
        assertThat(report.stopReason()).as("every call got through")
                .isNotIn(StopReason.MODEL_FAILED, StopReason.LIMIT);
        if (report.versions().stream().anyMatch(v -> v.failures().isEmpty())) { // else code rejected them all
            assertThat(run.trace()).filteredOn(e -> "critic".equals(e.data().get("purpose"))).isNotEmpty();
        }
    }
}
